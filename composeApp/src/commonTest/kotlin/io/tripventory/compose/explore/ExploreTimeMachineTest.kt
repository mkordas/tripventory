package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import com.russhwolf.settings.Settings
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExploreHistoryDto
import io.tripventory.shared.api.ExploreHistoryEntryDto
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class TimeMachineSettings : Settings {
    private val map = linkedMapOf<String, Any>()
    override val keys: Set<String> get() = map.keys.toSet()
    override val size: Int get() = map.size
    override fun clear() { map.clear() }
    override fun remove(key: String) { map.remove(key) }
    override fun hasKey(key: String): Boolean = key in map
    override fun putInt(key: String, value: Int) { map[key] = value }
    override fun getInt(key: String, defaultValue: Int): Int = map[key] as? Int ?: defaultValue
    override fun getIntOrNull(key: String): Int? = map[key] as? Int
    override fun putLong(key: String, value: Long) { map[key] = value }
    override fun getLong(key: String, defaultValue: Long): Long = map[key] as? Long ?: defaultValue
    override fun getLongOrNull(key: String): Long? = map[key] as? Long
    override fun putString(key: String, value: String) { map[key] = value }
    override fun getString(key: String, defaultValue: String): String = map[key] as? String ?: defaultValue
    override fun getStringOrNull(key: String): String? = map[key] as? String
    override fun putFloat(key: String, value: Float) { map[key] = value }
    override fun getFloat(key: String, defaultValue: Float): Float = map[key] as? Float ?: defaultValue
    override fun getFloatOrNull(key: String): Float? = map[key] as? Float
    override fun putDouble(key: String, value: Double) { map[key] = value }
    override fun getDouble(key: String, defaultValue: Double): Double = map[key] as? Double ?: defaultValue
    override fun getDoubleOrNull(key: String): Double? = map[key] as? Double
    override fun putBoolean(key: String, value: Boolean) { map[key] = value }
    override fun getBoolean(key: String, defaultValue: Boolean): Boolean = map[key] as? Boolean ?: defaultValue
    override fun getBooleanOrNull(key: String): Boolean? = map[key] as? Boolean
}

private class TimeMachineStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

private class FakeHistoryApi(
    private val stateHandler: suspend (String?) -> ExploreStateFetch,
    private val historyHandler: suspend (String, Int, Int) -> ExploreHistoryDto,
) : TravelDataApi {
    var historyCalls = 0
    override fun forExploreStateRead(accountNamespace: String, allowed: () -> Boolean): TravelDataApi =
        object : TravelDataApi by this {
            override fun isExploreStateReadCurrent() = allowed()
        }
    override suspend fun exploreState(knownRevision: String?): ExploreStateFetch = stateHandler(knownRevision)
    override suspend fun exploreHistory(revision: String, offset: Int, limit: Int): ExploreHistoryDto {
        historyCalls += 1
        return historyHandler(revision, offset, limit)
    }
    override suspend fun countriesProgress() = throw UnsupportedOperationException()
    override suspend fun updateCountryCategoryPreferences(request: io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto) = throw UnsupportedOperationException()
    override suspend fun searchPlaces(query: String, type: String?) = throw UnsupportedOperationException()
    override suspend fun previewFlightCsv(csvText: String) = throw UnsupportedOperationException()
    override suspend fun getFlightCsvPreview(batchId: String) = throw UnsupportedOperationException()
    override suspend fun reviewFlightCsv(batchId: String, request: io.tripventory.shared.api.CsvReviewRequestDto) = throw UnsupportedOperationException()
    override suspend fun resetFlightCsvReview(batchId: String) = throw UnsupportedOperationException()
    override suspend fun commitFlightCsv(batchId: String) = throw UnsupportedOperationException()
    override suspend fun topSightsProgress() = throw UnsupportedOperationException()
    override suspend fun listTopSights() = throw UnsupportedOperationException()
    override suspend fun listUnescoSights() = throw UnsupportedOperationException()
    override suspend fun listVisits() = throw UnsupportedOperationException()
    override suspend fun listVisitTimeline() = throw UnsupportedOperationException()
    override suspend fun createVisit(request: io.tripventory.shared.api.CreateVisitRequestDto) = throw UnsupportedOperationException()
    override suspend fun updateVisit(visitId: String, request: io.tripventory.shared.api.UpdateVisitRequestDto) = throw UnsupportedOperationException()
    override suspend fun deleteVisit(visitId: String) = throw UnsupportedOperationException()
    override suspend fun restoreActivity(activityId: String) = throw UnsupportedOperationException()
    override suspend fun listTrash() = throw UnsupportedOperationException()
    override suspend fun listCollections() = throw UnsupportedOperationException()
    override suspend fun createCollection(request: io.tripventory.shared.api.CreateCollectionRequestDto) = throw UnsupportedOperationException()
    override suspend fun listCollectionMembers(collectionId: String) = throw UnsupportedOperationException()
    override suspend fun addCollectionMember(collectionId: String, geoEntityId: String) = throw UnsupportedOperationException()
    override suspend fun removeCollectionMember(collectionId: String, geoEntityId: String) = throw UnsupportedOperationException()
}

class ExploreTimeMachineTest {

    @Test
    fun `ExploreViewModel Time Machine scrubs map counters and resets stale year`() = runTest {
        val storage = TimeMachineStorage()
        val p1 = PlaceSnapshotEntryDto(
            geoEntityId = "p-2021", entityType = "ATTRACTION", name = "Old Fort",
            countryName = "Test", countryIso3 = "TST", lifecycleStatus = "ACTIVE",
            latitude = 48.0, longitude = 2.0, categoryCode = "LANDMARK", rarityTier = "RARE",
            worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
            explore = ExploreMetadata(
                prominence = 1,
                artKey = "sight-old",
                unescoKind = "CULTURAL",
                countryIso3s = listOf("TST"),
                unescoRef = "600",
            ),
        )
        val p2 = p1.copy(
            geoEntityId = "p-2025", name = "New Tower", latitude = 49.0, longitude = 3.0,
            worldSetCodes = listOf("WORLD_ICONS_250"),
            explore = ExploreMetadata(prominence = 2, artKey = "sight-new", countryIso3s = listOf("TST")),
        )
        val pUnk = p1.copy(
            geoEntityId = "p-unk", name = "Undated Cave", latitude = 50.0, longitude = 4.0,
            worldSetCodes = listOf("WORLD_ICONS_250"),
            explore = ExploreMetadata(prominence = 3, artKey = "sight-unk", countryIso3s = listOf("TST")),
        )
        val places = listOf(p1, p2, pUnk)
        val snapshot = PlaceSnapshotDto(
            version = "ed-tm-1",
            places = places,
            exploreEdition = ExploreEdition(
                activeAttractionCount = places.size,
                unescoKindsByRef = mapOf("600" to "CULTURAL"),
            ),
        )
        val store = PlaceLocalStore(storage)
        val sync = PlaceCatalogSync({ _ -> PlaceSnapshotFetch.Updated(snapshot) }, store)
        val catalogue = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-tm")
        vm.camera.updateViewport(IntSize(800, 600), 1f)
        vm.loadCatalogue(catalogue, "en")

        val state = ExploreState(
            evidencesByPlace = mapOf(
                "p-2021" to listOf(PlaceEvidence("e1", "p-2021", EvidencePrecision.EXACT_DAY, LocalDate(2021, 5, 1), LocalDate(2021, 5, 1))),
                "p-2025" to listOf(PlaceEvidence("e2", "p-2025", EvidencePrecision.EXACT_DAY, LocalDate(2025, 8, 1), LocalDate(2025, 8, 1))),
                "p-unk" to listOf(PlaceEvidence("e3", "p-unk", EvidencePrecision.UNKNOWN)),
            ),
        )
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-tm",
                state = state,
                serverRevision = "rev-1",
                catalogueEdition = "ed-tm-1",
                freshness = ExploreFreshness.FRESH,
                historyRevision = "rev-1",
            )
        )
        vm.onMapSettled(io.tripventory.shared.explore.GeoBounds.WORLD, 2)

        // All-Time: 3 Been.
        assertNotNull(vm.uiState.value.catalogue, "Test catalogue must validate and load")
        assertEquals(3, vm.uiState.value.viewportResult.counts.been)

        // Scrub to 2021: only p-2021 is definitely Been; p-unk is isolated in uncertainBeenPlaceIds.
        vm.openTimeMachineAt(2021)
        val at2021 = vm.uiState.value
        assertTrue(at2021.timeMachineActive)
        assertEquals(2021, at2021.timeMachineYear)
        assertEquals(1, at2021.viewportResult.counts.been)
        assertEquals(InkState.INKED, at2021.effectiveExploreState.inkStateOf("p-2021"))
        assertEquals(InkState.GHOST, at2021.effectiveExploreState.inkStateOf("p-2025"))
        assertEquals(setOf("p-unk"), at2021.historicalProjection?.uncertainBeenPlaceIds)
        val projection = assertNotNull(at2021.historicalProjection)
        vm.onMapSettled(io.tripventory.shared.explore.GeoBounds.WORLD, 3)
        assertSame(projection, vm.uiState.value.historicalProjection)
        vm.onMapSettled(io.tripventory.shared.explore.GeoBounds.WORLD, 4)
        assertSame(projection, vm.uiState.value.historicalProjection)
        vm.setTimeMachineYear(2025)
        val later = assertNotNull(vm.uiState.value.historicalProjection)
        assertNotSame(projection, later)
        assertEquals(InkState.INKED, vm.uiState.value.effectiveExploreState.inkStateOf("p-2025"))

        // Scrub back to All-Time (null year) restores full count while keeping Time Machine bar open.
        vm.setTimeMachineYear(null)
        assertTrue(vm.uiState.value.timeMachineActive)
        assertEquals(3, vm.uiState.value.viewportResult.counts.been)
        assertNull(vm.uiState.value.historicalProjection)

        // Close Time Machine clears year and projection.
        vm.setTimeMachineActive(false)
        assertFalse(vm.uiState.value.timeMachineActive)
        assertNull(vm.uiState.value.timeMachineYear)

        // Stale timeMachineYear not present in eraYears resets cleanly to null (All time).
        vm.openTimeMachineAt(1999)
        assertNull(vm.uiState.value.timeMachineYear)
        assertNull(vm.uiState.value.historicalProjection)
        assertEquals(3, vm.uiState.value.viewportResult.counts.been)
    }

    @Test
    fun `ExploreStateStore ensureFullHistory recovers cleanly after CancellationException`() = runTest {
        val settings = TimeMachineSettings()
        val cache = OfflineReadCache(TimeMachineStorage(), "acct-c")
        val outbox = OfflineOutbox(settings, "acct-c")
        var attempt = 0
        val api = FakeHistoryApi(
            stateHandler = { ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-c", emptyList())) },
            historyHandler = { rev, _, _ ->
                attempt += 1
                if (attempt == 1) throw CancellationException("tab switched")
                ExploreHistoryDto("ed-1", rev, emptyList(), nextOffset = null)
            },
        )
        val store = ExploreStateStore("acct-c", api, cache, outbox)
        store.refresh("ed-1")

        var cancelled = false
        try {
            store.ensureFullHistory()
        } catch (_: CancellationException) {
            cancelled = true
        }
        assertTrue(cancelled)
        assertFalse(store.snapshot.value.historyLoading, "Cancellation must reset historyLoading")

        val recovered = store.ensureFullHistory()
        assertTrue(recovered.historyLoaded)
        assertFalse(recovered.historyLoading)
        assertEquals(2, api.historyCalls)
    }

    @Test
    fun `ExploreStateStore closedAcks override stale open episode in cachedFullHistory at same revision`() = runTest {
        val settings = TimeMachineSettings()
        val cache = OfflineReadCache(TimeMachineStorage(), "acct-ack")
        val outbox = OfflineOutbox(settings, "acct-ack")
        val openEp = WantEpisodeDto("ep-1", "p1", "2022-01-01T00:00:00Z", closedAt = null)
        val closedEp = openEp.copy(closedAt = "2024-06-01T00:00:00Z")
        val api = FakeHistoryApi(
            stateHandler = {
                ExploreStateFetch.Updated(
                    ExploreStateDto(
                        "ed-1", "rev-1",
                        listOf(ExplorePlaceStateDto("p1", ExplorePlaceStatus.WANT, "1", 0, emptyList(), currentIntent = openEp)),
                    )
                )
            },
            historyHandler = { rev, _, _ ->
                ExploreHistoryDto("ed-1", rev, listOf(ExploreHistoryEntryDto(intent = openEp)), nextOffset = null)
            },
        )
        val store = ExploreStateStore("acct-ack", api, cache, outbox)
        store.refresh("ed-1")
        assertTrue(store.ensureFullHistory().historyLoaded)

        // Simulate acknowledged CLEAR closing ep-1 before the next server state GET.
        val clearId = "123e4567-e89b-42d3-a456-426614174099"
        outbox.enqueue(
            "WANT_MUTATE",
            """{"wantMutation":{"geoEntityId":"p1","expectedIntentRevision":"1","action":"CLEAR","clientOccurredAt":"2024-06-01T00:00:00Z"}}""",
            1_000L,
            clientMutationId = clearId,
        )
        outbox.advanceChainedWantRevision(
            completedMutationId = clearId,
            newIntentRevision = "2",
            undoContext = null,
            appliedIntent = WantAppliedIntentDto("p1", currentIntent = null),
            closedIntent = closedEp,
        )
        outbox.remove(clearId)

        val snap = store.recompute("ed-1")
        val episodes = snap.state.wantEpisodesByPlace["p1"].orEmpty()
        assertEquals(1, episodes.size, "Closed ack must replace stale open episode instead of duplicating it")
        assertFalse(episodes.single().isOpen)
        assertFalse(snap.state.project("p1").hasOpenWant)
    }

    @Test
    fun `ExploreStateStore ensureFullHistory paginates, guards cached revision, retries, and clears on sign-out`() = runTest {
        val settings = TimeMachineSettings()
        val cache = OfflineReadCache(TimeMachineStorage(), "acct-h")
        val outbox = OfflineOutbox(settings, "acct-h")
        val ev1 = ExploreEvidenceDto("p1", "v1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2020-01-01", "2020-01-01")
        val ev2 = ExploreEvidenceDto("p1", "v2", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2022-01-01", "2022-01-01")
        val ev3 = ExploreEvidenceDto("p1", "v3", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2024-01-01", "2024-01-01")
        val closedEp = WantEpisodeDto("ep-old", "p1", "2021-01-01T00:00:00Z", closedAt = "2022-06-01T00:00:00Z")
        var failNext = false
        val api = FakeHistoryApi(
            stateHandler = {
                ExploreStateFetch.Updated(
                    ExploreStateDto(
                        "ed-1", "rev-live",
                        listOf(ExplorePlaceStateDto("p1", ExplorePlaceStatus.INKED, "1", 3, listOf(ev1, ev2))),
                    )
                )
            },
            historyHandler = { rev, offset, _ ->
                if (failNext) throw RuntimeException("Network down")
                if (offset == 0) {
                    ExploreHistoryDto("ed-1", rev, listOf(ExploreHistoryEntryDto(evidence = ev3)), nextOffset = 1)
                } else {
                    ExploreHistoryDto("ed-1", rev, listOf(ExploreHistoryEntryDto(intent = closedEp)), nextOffset = null)
                }
            },
        )
        val store = ExploreStateStore("acct-h", api, cache, outbox)

        // Cached-only state must never trigger history call.
        store.ensureFullHistory()
        assertEquals(0, api.historyCalls)

        // Refresh exposes live revision -> paginated history loads all 3 visits + closed episode.
        store.refresh("ed-1")
        val loaded = store.ensureFullHistory()
        assertTrue(loaded.historyLoaded)
        assertFalse(loaded.historyLoading)
        assertNull(loaded.historyError)
        assertEquals(2, api.historyCalls)
        assertEquals(3, loaded.state.evidencesByPlace["p1"]?.size)
        assertEquals(listOf("ep-old"), loaded.state.wantEpisodesByPlace["p1"]?.map { it.episodeId })

        // Calling again at same revision reuses cache without extra requests.
        store.ensureFullHistory()
        assertEquals(2, api.historyCalls)

        // Force retry on failure surfaces error cleanly without dropping state.
        failNext = true
        val failed = store.ensureFullHistory(forceRetry = true)
        assertNotNull(failed.historyError)
        assertTrue(failed.historyLoaded) // previous matching history stays usable

        // Sign-out clears full history and state completely.
        store.clearPrivateState()
        assertFalse(store.snapshot.value.historyLoaded)
        assertNull(store.snapshot.value.historyError)
        assertTrue(store.snapshot.value.state.evidencesByPlace.isEmpty())
    }
}
