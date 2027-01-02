package io.tripventory.compose.autopilot

import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.FlightApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitWorld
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
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.api.SplitRoadTripRequestDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.UpdateRoadTripMetadataRequestDto
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SessionCacheStorage
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * R03 regression suite proving:
 * 1. Offline cold-start with failing network APIs still starts local capture & records points.
 * 2. Adding a privacy zone through controller immediately drops fixes inside that zone and survives restart.
 * 3. Unchecking `exactTrackRecording` mid-session cuts the track recorder immediately without disabling foregroundAutoVisits.
 * 4. Turning on cloud sync later NEVER retroactively uploads a trip recorded local-only.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class AutopilotR03OfflineStartAndPrivacyZonesTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))

    private class LiveFakeRecorder : DeviceLocationRecorder {
        var active = false
        private var cb: ((DeviceLocationSample) -> Unit)? = null
        override fun start(languageTag: String, onSample: (DeviceLocationSample) -> Unit, onError: (DeviceLocationError) -> Unit) {
            active = true
            cb = onSample
        }
        override fun stop() { active = false }
        fun emit(s: DeviceLocationSample) { if (active) cb?.invoke(s) }
    }

    private class OfflineFailingAutopilotApi : AutopilotApi {
        var failNetwork = true
        override suspend fun getPreferences() = if (failNetwork) error("offline") else AutopilotPreferencesDto()
        override suspend fun updatePreferences(prefs: AutopilotPreferencesDto) = if (failNetwork) error("offline") else prefs
        override suspend fun recordQualityCounter(req: AutopilotQualityCounterRequestDto) = if (failNetwork) error("offline") else Unit
        override suspend fun getAutoVisitStatus() = if (failNetwork) error("offline") else AutoVisitStatusDto()
        override suspend fun listSuppressions() = emptyList<AutoVisitSuppressionDto>()
        override suspend fun clearSuppression(geoEntityId: String) = Unit
        override suspend fun resetSuppressions() = Unit
        override suspend fun revokeAllAutoVisits() = Unit
        override suspend fun listSegments(tripId: String) = emptyList<RoadTripSegmentDto>()
        override suspend fun upsertSegments(tripId: String, segments: List<RoadTripSegmentDto>) = segments
        override suspend fun updateTripMetadata(tripId: String, req: UpdateRoadTripMetadataRequestDto) = Unit
        override suspend fun splitTrip(tripId: String, req: SplitRoadTripRequestDto) = emptyMap<String, String>()
        override suspend fun mergeTrips(req: MergeRoadTripsRequestDto) = emptyMap<String, String>()
        val attempts = mutableListOf<Pair<String, FlightSplitRequestDto>>()
        val committed = mutableMapOf<String, FlightSplitResponseDto>()
        override suspend fun flightSplit(tripId: String, req: FlightSplitRequestDto): FlightSplitResponseDto {
            attempts += tripId to req
            val result = committed.getOrPut(req.clientMutationId) {
                FlightSplitResponseDto(tripId, req.flightSegmentId,
                    nextTripId = if (req.startNextTrip) "canonical-leg" else null,
                    operationId = req.clientMutationId)
            }
            if (failNetwork) error("response lost after commit")
            return result
        }
        override suspend fun undoLastOp(tripId: String) = Unit
        override suspend fun listShares() = emptyList<TravelTogetherShareDto>()
        override suspend fun createShare(req: CreateTravelTogetherShareRequestDto): TravelTogetherShareDto = error("offline")
        override suspend fun createInvite(shareId: String, req: CreateTravelTogetherInviteRequestDto): TravelTogetherInviteResponseDto = error("offline")
        override suspend fun revokeShare(shareId: String) = Unit
        override suspend fun readPublicShare(token: String): PublicTravelTogetherViewDto = error("offline")
    }

    private class OfflineRoadTripApi : RoadTripApi {
        var created: RoadTripDto? = null
        var startCalls = 0
        override suspend fun searchCities(query: String) = emptyList<io.tripventory.shared.api.PlaceDto>()
        override suspend fun createHistorical(request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun updateHistorical(tripId: String, request: io.tripventory.shared.api.HistoricalRoadTripRequestDto) = error("unused")
        override suspend fun startRecording(request: StartRoadTripRecordingRequestDto): RoadTripDto {
            startCalls++
            return created ?: error("offline")
        }
        override suspend fun appendPoints(tripId: String, points: List<RoadTripTrackPointRequestDto>) = error("offline")
        override suspend fun stopRecording(tripId: String) = error("offline")
        override suspend fun list() = emptyList<RoadTripDto>()
        override suspend fun get(tripId: String) = error("offline")
        override suspend fun uniqueContribution(tripId: String) = error("unused")
        override suspend fun delete(tripId: String) = Unit
        override suspend fun exportGpx(tripId: String) = ""
        override suspend fun previewGpx(gpx: String) = error("unused")
    }

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> stubApi(): T = Proxy.newProxyInstance(
        T::class.java.classLoader,
        arrayOf(T::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "myFlights", "searchAirports", "searchPlaces" -> emptyList<Any>()
            else -> throw UnsupportedOperationException("${T::class.java.simpleName}.${method.name}")
        }
    } as T

    @Test
    fun offlineFlightTraceSurvivesSplitAndRestartWithoutUploading() = runTest {
        var now = 1_783_670_400_000L
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(storage, "acct-r03")
        val readCache = OfflineReadCache(storage, "acct-r03")
        val recorder = LiveFakeRecorder()
        val api = OfflineFailingAutopilotApi()
        val roadApi = OfflineRoadTripApi()

        val placeStore = PlaceLocalStore(storage)
        val placeCat = PlaceOfflineCatalogue(placeStore, PlaceCatalogSync({ error("offline") }, placeStore))
        val airportStore = AirportLocalStore(storage)
        val airportCat = AirportOfflineCatalogue(airportStore, AirportCatalogSync({ error("offline") }, airportStore))
        val travelApi = stubApi<TravelDataApi>()
        val flightApi = stubApi<FlightApi>()
        val explore = ExploreStateStore("acct-r03", travelApi, readCache, outbox)

        fun controller() = AutopilotAccountController(
            accountNamespace = "acct-r03",
            scope = backgroundScope,
            autopilotApi = api,
            roadTripApi = roadApi,
            flightApi = flightApi,
            travelDataApi = travelApi,
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = null,
            rawLocationRecorder = recorder,
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {},
            clockMs = { now }
        )

        val first = controller()
        first.saveConsentsAndStart(AutopilotConsentMatrix(exactTrackRecording = true, landingDetection = true))
        testScheduler.runCurrent()
        first.updatePreferences(first.prefs.copy(autoFinishOnFlight = true, autoStartAfterFlight = true,
            flightSplitPolicy = "NEW_TRIP_AFTER_DESTINATION_FLIGHT"))
        testScheduler.runCurrent()
        val trip = checkNotNull(first.captureSession?.trip)
        val start = 1_783_670_400_000L
        first.seedPlannedFlightsForSession(listOf(io.tripventory.shared.autopilot.PlannedFlightWindow(
            "flight-1", "BGY", 45.67, 9.70, "ALC", 38.28, -0.56, start - 60_000L, start + 7_200_000L
        )))
        recorder.emit(DeviceLocationSample("00000000-0000-4000-8000-000000000030",
            "2026-07-10T08:00:00Z", 45.67, 9.70, 5.0, speedMetersPerSecond = 2.0))
        testScheduler.runCurrent()
        repeat(5) { index ->
            now = start + 1_800_000L + index * 1_000L
            recorder.emit(DeviceLocationSample("00000000-0000-4000-8000-00000000004$index",
                "2026-07-10T08:30:0${index}Z", 44.0, 9.0 + index * 0.003, 5.0, speedMetersPerSecond = 240.0))
            testScheduler.runCurrent()
        }
        now = start + 7_200_000L
        val landingId = "00000000-0000-4000-8000-000000000050"
        recorder.emit(DeviceLocationSample(landingId, "2026-07-10T10:00:00Z", 38.28, -0.56, 5.0,
            speedMetersPerSecond = 3.0))
        testScheduler.runCurrent()
        assertTrue(recorder.active)
        val nextId = checkNotNull(first.captureSession?.trip?.id)
        assertTrue(nextId != trip.id)
        assertEquals(landingId, first.captureSession!!.currentSamples.single().sampleId)
        assertEquals(0L, first.captureSession!!.currentSamples.single().sequenceNo)
        assertTrue(api.attempts.isEmpty())
        assertTrue(outbox.pending().isEmpty())
        val restored = controller()
        restored.loadTripDetails(restored.trips.single { it.id == trip.id })
        assertTrue(restored.effectiveSamples().none { it.sampleId == landingId })
        assertEquals(6, restored.effectiveSamples().size)
        assertEquals(landingId, restored.captureSession!!.loadAllDurableSamples(nextId).single().sampleId)
        val segments = restored.effectiveSegments()
        val projection = io.tripventory.shared.autopilot.AutopilotPublicProjection.build(
            "", segments, restored.effectiveSamples(), emptyList()
        )
        val trace = io.tripventory.shared.autopilot.recordedFlightTracks(segments, projection).single()
        assertEquals("flight-1", trace.flightId)
        assertTrue(trace.fixes.size >= 3)
        assertTrue(trace.distanceMeters in 450.0..1100.0)
    }

    @Test
    fun splitFromHistoryRetriesLostResponseOnRestartAndRebindsRecorder() = runTest {
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(storage, "acct-r03")
        val readCache = OfflineReadCache(storage, "acct-r03")
        val recorder = LiveFakeRecorder()
        val api = OfflineFailingAutopilotApi()
        val roadApi = OfflineRoadTripApi()


        val placeStore = PlaceLocalStore(storage)
        val placeCat = PlaceOfflineCatalogue(placeStore, PlaceCatalogSync({ error("offline") }, placeStore))
        val airportStore = AirportLocalStore(storage)
        val airportCat = AirportOfflineCatalogue(airportStore, AirportCatalogSync({ error("offline") }, airportStore))
        val travelApi = stubApi<TravelDataApi>()
        val flightApi = stubApi<FlightApi>()
        val explore = ExploreStateStore("acct-r03", travelApi, readCache, outbox)


        fun controller() = AutopilotAccountController(
            accountNamespace = "acct-r03",
            scope = backgroundScope,
            autopilotApi = api,
            roadTripApi = roadApi,
            flightApi = flightApi,
            travelDataApi = travelApi,
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = null,
            rawLocationRecorder = recorder,
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {},
            clockMs = { 1_783_670_400_000L }
        )

        val active = RoadTripDto(id = "active", activityId = "drive", title = "Before flight",
            captureMode = "GPS_RECORDING", status = "RECORDING", rowVersion = 1L,
            createdAt = "2026-07-09T12:00:00Z", startedAt = "2026-07-09T12:00:00Z")
        roadApi.created = active
        val consent = AutopilotConsentMatrix(exactTrackRecording = true, cloudTrackSync = true, landingDetection = true)
        val first = controller()
        first.saveConsentsAndStart(consent)
        testScheduler.runCurrent()
        assertTrue(recorder.active)
        first.loadTripDetails(active.copy(id = "history", status = "COMPLETED"))
        first.executeFlightSplit("flight", 1_783_660_000_000L, true, 1_783_670_000_000L)
        testScheduler.runCurrent()
        assertEquals("active", api.attempts.single().first)
        assertEquals("history", first.selectedTrip?.id)
        assertEquals("active", first.captureSession?.trip?.id)
        assertFalse(recorder.active)
        api.failNetwork = false
        val restarted = controller()
        restarted.saveConsentsAndStart(consent)
        testScheduler.runCurrent()
        assertEquals(2, api.attempts.size)
        assertEquals(api.attempts.first(), api.attempts.last())
        assertEquals(1, api.committed.size)
        assertEquals(1, roadApi.startCalls)
        assertEquals("canonical-leg", restarted.captureSession?.trip?.id)
        assertTrue(recorder.active)
        recorder.emit(DeviceLocationSample("00000000-0000-4000-8000-000000000033", "2026-07-10T08:00:00Z", 38.282, -0.558, 6.0))
        testScheduler.runCurrent()
        assertEquals("canonical-leg", restarted.captureSession!!.loadAllDurableSamples("canonical-leg").single().sessionId)
    }

    @Test
    fun offlineColdStartPrivacyZoneAndLiveTrackCutoffWorkWithoutNetwork() = runTest {
        val storage = SessionCacheStorage()
        val outbox = OfflineOutbox(storage, "acct-r03")
        val readCache = OfflineReadCache(storage, "acct-r03")
        val recorder = LiveFakeRecorder()
        val api = OfflineFailingAutopilotApi()
        val roadApi = OfflineRoadTripApi()
        val world = AutoVisitWorld(backgroundScope)

        val placeStore = PlaceLocalStore(storage)
        val placeCat = PlaceOfflineCatalogue(placeStore, PlaceCatalogSync({ error("offline") }, placeStore))
        val airportStore = AirportLocalStore(storage)
        val airportCat = AirportOfflineCatalogue(airportStore, AirportCatalogSync({ error("offline") }, airportStore))
        val travelApi = stubApi<TravelDataApi>()
        val flightApi = stubApi<FlightApi>()
        val explore = ExploreStateStore("acct-r03", travelApi, readCache, outbox)

        var caught: Throwable? = null
        val controllerScope = kotlinx.coroutines.CoroutineScope(
            backgroundScope.coroutineContext +
                kotlinx.coroutines.SupervisorJob() +
                kotlinx.coroutines.CoroutineExceptionHandler { _, t -> caught = t }
        )
        val controller = AutopilotAccountController(
            accountNamespace = "acct-r03",
            scope = controllerScope,
            autopilotApi = api,
            roadTripApi = roadApi,
            flightApi = flightApi,
            travelDataApi = travelApi,
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = world.engine,
            rawLocationRecorder = recorder,
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {},
            clockMs = { 1_783_670_400_000L }
        )

        // 1. Offline cold-start with cloud sync OFF starts local capture immediately.
        controller.saveConsentsAndStart(
            AutopilotConsentMatrix(
                foregroundAutoVisits = true,
                exactTrackRecording = true,
                cloudTrackSync = false
            )
        )
        advanceUntilIdle()
        val job = controller.lastStartJob
        job?.join()
        assertTrue(
            recorder.active,
            "Local recorder MUST start even when autopilotApi is offline " +
                "(caught=$caught, jobActive=${job?.isActive}, jobCancelled=${job?.isCancelled}, jobCompleted=${job?.isCompleted}, " +
                "pendingPrefsSync=${controller.pendingPrefsSync}, lastError=${controller.lastError}, busy=${controller.busy}, " +
                "trip=${controller.selectedTrip?.id}, running=${controller.captureSession?.running}, msg=${controller.captureSession?.message})"
        )
        assertTrue(controller.pendingPrefsSync, "Failed remote prefs sync must be recorded for retry")
        assertEquals(0, roadApi.startCalls, "Local-only recording must NOT call roadTripApi.startRecording")

        val localTripId = controller.selectedTrip!!.id
        // 2. Add privacy zone around Home (45.70, 10.70, 300m) -> sample inside dropped, sample outside saved!
        controller.addPrivacyZone("Home", 45.70, 10.70, 300.0)
        recorder.emit(DeviceLocationSample("00000000-0000-4000-8000-000000000001", "2026-07-10T08:00:00Z", 45.7001, 10.7001, 6.0))
        recorder.emit(DeviceLocationSample("00000000-0000-4000-8000-000000000002", "2026-07-10T08:00:10Z", 45.7500, 10.7500, 6.0))
        advanceUntilIdle()
        controller.captureSession!!.awaitInFlightWrites()
        val storedAfter = controller.captureSession!!.loadAllDurableSamples(localTripId)
        assertEquals(1, storedAfter.size, "Sample inside privacy zone must be dropped while sample outside is kept")
        assertEquals("00000000-0000-4000-8000-000000000002", storedAfter.first().sampleId)

        // 3. Uncheck exactTrackRecording mid-session -> cuts recorder immediately, keeps foregroundAutoVisits active!
        controller.saveConsentsAndStart(
            AutopilotConsentMatrix(
                foregroundAutoVisits = true,
                exactTrackRecording = false,
                cloudTrackSync = false
            )
        )
        advanceUntilIdle()
        controller.lastStartJob?.join()
        assertFalse(recorder.active, "Unchecking exactTrackRecording MUST immediately stop track recorder")
        assertTrue(controller.consents.foregroundAutoVisits, "foregroundAutoVisits must stay active")

        // 4. Reconnect and turn on cloud sync -> NEVER retroactively uploads local-only trip!
        api.failNetwork = false
        controller.updatePreferences(controller.prefs.copy(onDeviceOnly = false, cloudTrackSync = true))
        advanceUntilIdle()
        assertTrue(outbox.pending().isEmpty(), "Local-only trip must NEVER be retroactively queued when sync turns on")

        // 5. Privacy zone persists across controller restart.
        val restarted = AutopilotAccountController(
            accountNamespace = "acct-r03",
            scope = backgroundScope,
            autopilotApi = api,
            roadTripApi = roadApi,
            flightApi = flightApi,
            travelDataApi = travelApi,
            exploreStore = explore,
            placeCatalogue = placeCat,
            airportCatalogue = airportCat,
            outbox = outbox,
            localStorage = storage,
            autoVisitEngine = world.engine,
            rawLocationRecorder = LiveFakeRecorder(),
            isWebPlatform = false,
            languageTagProvider = { "en" },
            stringsProvider = { strings },
            flushQueue = {},
            clockMs = { 1_783_670_500_000L }
        )
        assertEquals(1, restarted.privacyZones.size, "Privacy zone must persist across restart")
        assertEquals("Home", restarted.privacyZones.first().localLabel)
        assertTrue(restarted.trips.any { it.id == localTripId }, "Local-only trip index must survive restart")
        controllerScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }
}
