package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.FlightApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.shared.api.AutoVisitStatusDto
import io.tripventory.shared.api.AutoVisitSuppressionDto
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.AutopilotQualityCounterRequestDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.FlightSplitResponseDto
import io.tripventory.shared.api.MergeRoadTripsRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SessionCacheStorage
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/**
 * R05 regression suite proving:
 * 1. Undo deletes the exact `visitId` passed in the episode (never an unrelated manual visit).
 * 2. Manual visits are refused cleanly with zero backend delete calls.
 * 3. API failure keeps the episode visible, records `pendingUndoRetryIds`, and retry succeeds cleanly.
 * 4. Single-episode undo does NOT suppress future visits unless `suppressFuture = true`.
 * 5. Undone episode tombstones persist across controller restart.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AutopilotR05EpisodeScopedUndoTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> proxy(crossinline handler: (String, Array<out Any?>?) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            handler(method.name, args)
        } as T

    private fun stubAutopilotApi() = object : AutopilotApi {
        override suspend fun getPreferences() = AutopilotPreferencesDto()
        override suspend fun updatePreferences(prefs: AutopilotPreferencesDto) = prefs
        override suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto) = Unit
        override suspend fun getAutoVisitStatus() = AutoVisitStatusDto()
        override suspend fun listSuppressions() = emptyList<AutoVisitSuppressionDto>()
        override suspend fun clearSuppression(geoEntityId: String) = Unit
        override suspend fun resetSuppressions() = Unit
        override suspend fun revokeAllAutoVisits() = Unit
        override suspend fun listSegments(tripId: String) = emptyList<RoadTripSegmentDto>()
        override suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>) = segments
        override suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto) = Unit
        override suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto) = emptyMap<String, String>()
        override suspend fun mergeTrips(req: MergeRoadTripsRequestDto) = emptyMap<String, String>()
        override suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto) =
            FlightSplitResponseDto(tripId, req.flightSegmentId, operationId = req.clientMutationId)
        override suspend fun undoLastOp(tripId: String) = Unit
        override suspend fun listShares() = emptyList<io.tripventory.shared.api.TravelTogetherShareDto>()
        override suspend fun createShare(req: CreateTravelTogetherShareRequestDto) = error("unused")
        override suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto) = error("unused")
        override suspend fun revokeShare(shareId: String) = Unit
        override suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto = error("unused")
    }

    @Test
    fun undoTargetsExactVisitIdProtectsManualAndRetriesOnFailure() = runTest {
        val deletedIds = mutableListOf<String>()
        var failDelete = true
        val travelApi = proxy<TravelDataApi> { name, args ->
            when (name) {
                "deleteVisit" -> {
                    if (failDelete) throw IllegalStateException("offline 503")
                    deletedIds += args!![0] as String
                    Unit
                }
                "searchPlaces" -> emptyList<Any>()
                else -> throw UnsupportedOperationException("TravelDataApi.$name")
            }
        }
        val flightApi = proxy<FlightApi> { name, _ -> if (name == "myFlights") emptyList<Any>() else error(name) }
        val roadApi = proxy<RoadTripApi> { name, _ -> if (name == "list") emptyList<Any>() else error(name) }

        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(storage, "acct-r05")
        val readCache = OfflineReadCache(storage, "acct-r05")
        val placeStore = PlaceLocalStore(storage)
        val placeCat = PlaceOfflineCatalogue(placeStore, PlaceCatalogSync({ error("offline") }, placeStore))
        val airportStore = AirportLocalStore(storage)
        val airportCat = AirportOfflineCatalogue(airportStore, AirportCatalogSync({ error("offline") }, airportStore))
        val explore = ExploreStateStore("acct-r05", travelApi, readCache, outbox)
        val scope = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob())

        val controller = AutopilotAccountController(
            accountNamespace = "acct-r05",
            scope = scope,
            autopilotApi = stubAutopilotApi(),
            roadTripApi = roadApi,
            flightApi = flightApi,
            travelDataApi = travelApi,
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = null,
            rawLocationRecorder = null as DeviceLocationRecorder?,
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {}
        )

        val manualFact = ConfirmedDiscoveryFact(
            geoEntityId = "place-shared", name = "Castle", categoryCode = "CASTLE", countryCode = "ITA",
            score = 9.2, confirmed = true, isFirstVisit = true,
            episodeId = "ep-manual", visitId = "v-manual-1", source = "MANUAL"
        )
        val autoFact = ConfirmedDiscoveryFact(
            geoEntityId = "place-shared", name = "Castle", categoryCode = "CASTLE", countryCode = "ITA",
            score = 9.2, confirmed = true, isFirstVisit = false,
            episodeId = "ep-auto-2", visitId = "v-auto-2", source = "AUTO_VISIT"
        )

        // 1. Manual visit MUST be rejected with zero backend deletes.
        controller.undoDiscoveryEpisode(manualFact)
        advanceUntilIdle()
        assertTrue(deletedIds.isEmpty(), "Manual visit must NEVER be deleted by Autopilot undo")
        assertNotNull(controller.lastError)

        // 2. Backend failure keeps auto episode NOT undone and marks pendingUndoRetryIds.
        controller.undoDiscoveryEpisode(autoFact, suppressFuture = false)
        advanceUntilIdle()
        controller.lastActionJob?.join()
        assertTrue("ep-auto-2" in controller.pendingUndoRetryIds, "Failed undo must remain pending for retry")
        assertFalse(controller.discoveryProjector.isUndone("ep-auto-2"), "Failed undo must NOT mark episode undone")

        // 3. Retry succeeds: deletes EXACT visitId, does NOT touch manual visit, does NOT suppress future.
        failDelete = false
        controller.undoDiscoveryEpisode(autoFact, suppressFuture = false)
        advanceUntilIdle()
        controller.lastActionJob?.join()
        assertEquals(listOf("v-auto-2"), deletedIds, "Undo must delete ONLY exact episode visitId")
        assertTrue(controller.discoveryProjector.isUndone("ep-auto-2"))
        assertFalse(controller.discoveryProjector.isUndone("ep-manual"))
        assertFalse("place-shared" in controller.suppressedIds, "Single-episode undo must NOT suppress future visits")
        assertTrue("ep-auto-2" !in controller.pendingUndoRetryIds)

        // 4. Tombstone persists across restart.
        val restarted = AutopilotDiscoveryProjector(storage, "acct-r05", io.tripventory.shared.autopilot.TripRecapAndCoverageEngine())
        assertTrue(restarted.isUndone("ep-auto-2"))
        assertFalse(restarted.isUndone("ep-manual"))

        // 5. Engine-less episodeId-only non-manual discovery can still be undone and optionally suppressed.
        val epOnly = ConfirmedDiscoveryFact(
            geoEntityId = "place-ep-only", name = "Arco Castle", categoryCode = "CASTLE", countryCode = "ITA",
            score = 8.9, confirmed = true, isFirstVisit = true,
            episodeId = "ep-only-99", visitId = null, suggestionId = null, source = "AUTO_VISIT"
        )
        controller.undoDiscoveryEpisode(epOnly, suppressFuture = true)
        advanceUntilIdle()
        controller.lastActionJob?.join()
        assertTrue(controller.discoveryProjector.isUndone("ep-only-99"))
        assertTrue("place-ep-only" in controller.suppressedIds)
        val restartedAgain = AutopilotDiscoveryProjector(storage, "acct-r05", io.tripventory.shared.autopilot.TripRecapAndCoverageEngine())
        assertTrue(restartedAgain.isUndone("ep-only-99"))
        scope.coroutineContext[Job]?.cancel()
    }
}
