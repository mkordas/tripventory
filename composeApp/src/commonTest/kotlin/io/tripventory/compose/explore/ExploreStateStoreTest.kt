package io.tripventory.compose.explore

import com.russhwolf.settings.Settings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.KtorOfflineMutationTransport
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantEpisodeDto
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.api.WantUndoContextDto
import io.tripventory.shared.api.WantAppliedIntentDto
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.offline.ActivitySoftDeletePayload
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.WantMutationEnvelope
import io.ktor.http.content.TextContent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class MapSettingsFake : Settings {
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

private class TestCacheStorage(var failWithQuota: Boolean = false) : OfflineCacheStorage {
    var discardOnPersistence = false
    override suspend fun awaitPersistence() {
        if (discardOnPersistence) map.clear()
    }
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        if (failWithQuota) throw RuntimeException("QuotaExceededError: storage full")
        map[key] = value
    }
    override fun remove(key: String) { map.remove(key) }
}

private class FakeExploreApi(
    var handler: suspend (String?) -> ExploreStateFetch = { ExploreStateFetch.NotModified },
) : TravelDataApi {
    val seenRevisions = mutableListOf<String?>()
    override suspend fun exploreState(knownRevision: String?): ExploreStateFetch {
        seenRevisions += knownRevision
        return handler(knownRevision)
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

@Serializable
private data class SoftDeleteEnvelope(val activitySoftDelete: ActivitySoftDeletePayload)

class ExploreStateStoreTest {
    @Test
    fun experienceInterestsPersistPerAccountAndClearOnSignOut() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        fun store(account: String) = ExploreStateStore(account, FakeExploreApi(),
            OfflineReadCache(storage, account), OfflineOutbox(settings, account))
        val selected = setOf(io.tripventory.shared.experience.TravelerInterestPreset.SPECTACLE_FIRST,
            io.tripventory.shared.experience.TravelerInterestPreset.CALM_ATMOSPHERE)
        val observed = store("a")
        assertTrue(observed.personalInterests.value.isEmpty())
        observed.saveExperienceInterests(selected)
        assertEquals(selected, observed.personalInterests.value)
        assertEquals(selected, store("a").experienceInterests())
        assertTrue(store("b").experienceInterests().isEmpty())
        store("a").clearPrivateState()
        observed.refreshPersonalPreferences()
        assertTrue(observed.personalInterests.value.isEmpty())
        observed.saveExperienceInterests(selected)
        observed.clearPrivateState()
        assertTrue(observed.personalInterests.value.isEmpty())
        assertTrue(store("a").experienceInterests().isEmpty())
    }

    @Test
    fun experienceFitConstraintsPersistPerAccountAndClearOnSignOut() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        fun store(account: String) = ExploreStateStore(account, FakeExploreApi(),
            OfflineReadCache(storage, account), OfflineOutbox(settings, account))
        val constraints = ExperienceFitConstraints(maxMinutes = 120, admissionBudgetMajor = 30L, admissionCurrency = "EUR")
        store("a").saveExperienceFitConstraints(constraints)
        assertEquals(constraints, store("a").experienceFitConstraints())
        assertEquals(ExperienceFitConstraints(), store("b").experienceFitConstraints())
        store("a").clearPrivateState()
        assertEquals(ExperienceFitConstraints(), store("a").experienceFitConstraints())
    }

    @Test
    fun experienceFitConstraintsSanitizeInvalidAndOrphanedValues() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        val cache = OfflineReadCache(storage, "a")
        val store = ExploreStateStore("a", FakeExploreApi(), cache, OfflineOutbox(settings, "a"))
        cache.save(
            OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS,
            ExperienceFitConstraints.serializer(),
            ExperienceFitConstraints(maxMinutes = 0, admissionBudgetMajor = 30L, admissionCurrency = null),
        )
        assertEquals(ExperienceFitConstraints(), store.experienceFitConstraints())
        cache.save(
            OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS,
            ExperienceFitConstraints.serializer(),
            ExperienceFitConstraints(maxMinutes = -15, admissionBudgetMajor = -5L, admissionCurrency = " eur "),
        )
        assertEquals(ExperienceFitConstraints(admissionCurrency = "EUR"), store.experienceFitConstraints())
    }
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun `KtorTravelDataApi sends If-None-Match for exploreState and routes Want mutations`() = runTest {
        val requests = mutableListOf<Pair<HttpMethod, String>>()
        var seenIfNoneMatch: String? = null
        val engine = MockEngine { req ->
            requests += req.method to req.url.encodedPath
            when (req.url.encodedPath) {
                "/api/v1/explore/state" -> {
                    seenIfNoneMatch = req.headers[HttpHeaders.IfNoneMatch]
                    if (seenIfNoneMatch == "\"rev-1\"") {
                        respond("", HttpStatusCode.NotModified)
                    } else {
                        respond(
                            json.encodeToString(ExploreStateDto.serializer(), ExploreStateDto("ed-1", "rev-1", emptyList())),
                            HttpStatusCode.OK,
                            headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                        )
                    }
                }
                else -> respond(
                    """{"intentRevision":"rev-2"}""",
                    HttpStatusCode.OK,
                    headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            }
        }
        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val api = KtorTravelDataApi(client, "https://api.test")

        val updated = assertIs<ExploreStateFetch.Updated>(api.exploreState(null))
        assertEquals("rev-1", updated.state.revision)
        assertEquals(ExploreStateFetch.NotModified, api.exploreState("rev-1"))
        assertEquals("\"rev-1\"", seenIfNoneMatch)

        val placeId = "11111111-1111-4111-8111-111111111111"
        val opId = "22222222-2222-4222-8222-222222222222"
        api.mutateWant(placeId, WantMutationDto(opId, "0", WantAction.SET))
        api.mutateWant(placeId, WantMutationDto(opId, "rev-2", WantAction.CLEAR))
        api.mutateWant(placeId, WantMutationDto(opId, "rev-2", WantAction.LINK, evidenceId = opId))
        api.mutateWant(placeId, WantMutationDto(opId, "rev-2", WantAction.DELETE_HISTORY, episodeId = opId))
        api.mutateWant(placeId, WantMutationDto(opId, "rev-2", WantAction.UNDO, episodeId = opId))

        assertTrue(requests.contains(HttpMethod.Put to "/api/v1/explore/want/$placeId"))
        assertTrue(requests.contains(HttpMethod.Delete to "/api/v1/explore/want/$placeId"))
        assertTrue(requests.contains(HttpMethod.Post to "/api/v1/explore/want/$placeId/fulfilment"))
        assertTrue(requests.contains(HttpMethod.Delete to "/api/v1/explore/want/$placeId/history"))
        assertTrue(requests.contains(HttpMethod.Post to "/api/v1/explore/want/$placeId/undo"))
    }

    @Test
    fun `account switch and sign-out prevent any cross-user leak`() = runTest {
        val sharedStorage = TestCacheStorage()
        val sharedSettings = MapSettingsFake()
        val placeId = "place-secret"
        val apiA = FakeExploreApi {
            ExploreStateFetch.Updated(
                ExploreStateDto(
                    "ed-1", "rev-a",
                    listOf(
                        ExplorePlaceStateDto(
                            placeId, ExplorePlaceStatus.WANT, "1", 0, emptyList(),
                            WantEpisodeDto("ep-a", placeId, "2026-05-01T10:00:00Z"),
                        )
                    ),
                )
            )
        }
        val apiB = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-b", emptyList())) }

        val storeA = ExploreStateStore("acct-a", apiA, OfflineReadCache(sharedStorage, "acct-a"), OfflineOutbox(sharedSettings, "acct-a"))
        storeA.refresh("ed-1")
        storeA.enqueueWant("place-offline-a", WantAction.SET)
        assertEquals(InkState.WANT, storeA.snapshot.value.state.inkStateOf(placeId))
        assertEquals(InkState.WANT, storeA.snapshot.value.state.inkStateOf("place-offline-a"))

        // Switching to Account B must never see Account A's cached Want or pending outbox.
        val storeB = ExploreStateStore("acct-b", apiB, OfflineReadCache(sharedStorage, "acct-b"), OfflineOutbox(sharedSettings, "acct-b"))
        storeB.loadCached("ed-1")
        assertEquals(InkState.GHOST, storeB.snapshot.value.state.inkStateOf(placeId))
        assertEquals(InkState.GHOST, storeB.snapshot.value.state.inkStateOf("place-offline-a"))
        assertEquals(0, storeB.snapshot.value.appliedPendingCount)

        // Sign-out clears Account A's private cache.
        storeA.clearPrivateState()
        assertEquals(InkState.GHOST, storeA.snapshot.value.state.inkStateOf(placeId))
        val reloadedA = ExploreStateStore("acct-a", apiA, OfflineReadCache(sharedStorage, "acct-a"), OfflineOutbox(sharedSettings, "acct-a"))
        reloadedA.loadCached("ed-1")
        assertEquals(InkState.GHOST, reloadedA.snapshot.value.state.inkStateOf(placeId))
    }

    @Test
    fun `place history waits for a live revision after restoring cache`() = runTest {
        val cache = OfflineReadCache(TestCacheStorage(), "acct-1")
        val api = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-current", emptyList())) }
        val store = ExploreStateStore("acct-1", api, cache, OfflineOutbox(MapSettingsFake(), "acct-1"))
        cache.save(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(),
            ExploreStateDto("ed-1", "rev-old", emptyList()))

        val cached = store.loadCached("ed-1")
        assertEquals("rev-old", cached.serverRevision, "Cached controls are still available")
        assertFalse(shouldOfferHistoryRetry(cached, requestFailed = false), "Initial cache hydration is not a failure")
        assertEquals(null, cached.historyRevision, "Do not request history against a persisted revision on reload")
        assertEquals("rev-current", store.refresh().historyRevision)
        assertEquals(listOf<String?>("rev-old"), api.seenRevisions)

        // A subsequent cache load cannot exchange the validated revision for an older persisted one.
        cache.save(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(),
            ExploreStateDto("ed-1", "rev-old", emptyList()))
        assertEquals(null, store.loadCached().historyRevision)
        api.handler = { ExploreStateFetch.NotModified }
        assertEquals("rev-old", store.refresh().historyRevision, "304 explicitly revalidates the cached revision")
        api.handler = { throw IllegalStateException("offline") }
        val offline = store.refresh()
        assertEquals("rev-old", offline.serverRevision)
        assertEquals(null, offline.historyRevision)
        assertTrue(shouldOfferHistoryRetry(offline, requestFailed = false), "Failed refresh must not hide recovery")
        api.handler = { ExploreStateFetch.NotModified }
        val recovered = store.refresh()
        assertEquals("rev-old", recovered.historyRevision)
        assertFalse(shouldOfferHistoryRetry(recovered, requestFailed = false))
        assertTrue(shouldOfferHistoryRetry(recovered, requestFailed = true), "Keep retry after a history-only failure")
    }

    @Test
    fun `history revision stays unavailable through mutation acknowledgement and refresh`() = runTest {
        val sending = CompletableDeferred<Unit>()
        val acknowledge = CompletableDeferred<Unit>()
        val refreshing = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        val api = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "before", emptyList())) }
        val outbox = OfflineOutbox(MapSettingsFake(), "history-sync")
        val engine = OfflineSyncEngine(outbox) {
            sending.complete(Unit)
            acknowledge.await()
            MutationSendResult.Applied
        }
        val store = ExploreStateStore("history-sync", api, OfflineReadCache(TestCacheStorage(), "history-sync"), outbox, engine)
        assertEquals("before", store.refresh().historyRevision)
        store.enqueueWant("test-place", WantAction.SET)
        val sync = async { store.syncAndRefresh() }
        sending.await()

        assertEquals(null, store.snapshot.value.historyRevision, "Do not start new history reads during the write")
        api.handler = { ExploreStateFetch.NotModified }
        assertEquals(null, store.refresh().historyRevision, "Concurrent validation cannot republish the old revision")
        api.handler = {
            refreshing.complete(Unit)
            releaseRefresh.await()
            ExploreStateFetch.Updated(ExploreStateDto("ed", "after", emptyList()))
        }

        acknowledge.complete(Unit)
        refreshing.await()
        assertEquals(null, store.snapshot.value.historyRevision, "The acknowledged write still requires revalidation")
        releaseRefresh.complete(Unit)
        assertEquals(1, sync.await().applied)
        assertEquals("after", store.snapshot.value.historyRevision)
    }

    @Test
    fun `global sync does not load unopened Explore state`() = runTest {
        val api = FakeExploreApi { error("Unopened Explore should not fetch state during global sync") }
        val namespace = "history-global-sync"
        val store = ExploreStateStore(namespace, api, OfflineReadCache(TestCacheStorage(), namespace), OfflineOutbox(MapSettingsFake(), namespace))

        assertEquals(0, store.syncAndRefresh(refreshUnloaded = false).applied)
        assertTrue(api.seenRevisions.isEmpty())
        assertEquals(null, store.snapshot.value.historyRevision)
    }

    @Test
    fun `closed history retry is available only when refresh and history request have finished`() {
        assertTrue(canRetryHistory(refreshing = false, loading = false))
        assertFalse(canRetryHistory(refreshing = true, loading = false))
        assertFalse(canRetryHistory(refreshing = true, loading = true))
        assertFalse(canRetryHistory(refreshing = false, loading = true))
    }

    @Test
    fun `history retry handoff releases if another refresh invalidates it before the effect`() = runTest {
        val cache = OfflineReadCache(TestCacheStorage(), "acct-1")
        val api = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-current", emptyList())) }
        val store = ExploreStateStore("acct-1", api, cache, OfflineOutbox(MapSettingsFake(), "acct-1"))

        // Retry has published a live revision, but Compose has not started the history effect.
        val handedOff = requireNotNull(store.refresh("ed-1").historyRevision)
        assertFalse(canRetryHistory(false, false, handedOff, store.snapshot.value.historyRevision))

        api.handler = { throw IllegalStateException("connection lost during another refresh") }
        val invalidated = store.refresh()
        assertTrue(shouldOfferHistoryRetry(invalidated, requestFailed = false))
        assertTrue(canRetryHistory(false, false, handedOff, invalidated.historyRevision),
            "An ineligible revision has no request effect to release the gate")
        assertFalse(canRetryHistory(true, false, handedOff, invalidated.historyRevision),
            "Invalidation must not unlock an unrelated active refresh")
        assertFalse(canRetryHistory(false, true, handedOff, invalidated.historyRevision),
            "Invalidation must not unlock an unrelated active history request")

        api.handler = { ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-new", emptyList())) }
        assertTrue(canRetryHistory(false, false, handedOff, store.refresh().historyRevision),
            "A superseding revision must not inherit the obsolete handoff")
    }

    @Test
    fun deniedExploreStateRetiresProjectionAndSurvivesRestartWithoutLosingPendingWrites() = runTest {
        val account = "denied-account"
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        val cache = OfflineReadCache(storage, account)
        val outbox = OfflineOutbox(settings, account)
        val previous = ExploreStateDto("ed", "before", listOf(
            ExplorePlaceStateDto("private-place", ExplorePlaceStatus.WANT, "1", 0, emptyList(),
                WantEpisodeDto("private-episode", "private-place", "2026-01-01T10:00:00Z")),
        ))
        val api = FakeExploreApi { ExploreStateFetch.Updated(previous) }
        val store = ExploreStateStore(account, api, cache, outbox)
        store.refresh("ed")
        store.enqueueWant("pending-place", WantAction.SET)
        assertEquals(InkState.WANT, store.snapshot.value.state.inkStateOf("private-place"))
        val pending = outbox.pending()
        api.handler = { throw io.tripventory.compose.ApiCallException(403, "Forbidden") }
        val denied = store.refresh("ed")
        assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, denied.freshness)
        assertEquals(null, denied.serverRevision)
        assertEquals(null, denied.historyRevision)
        assertEquals(InkState.GHOST, denied.state.inkStateOf("private-place"))
        assertEquals(InkState.GHOST, denied.state.inkStateOf("pending-place"))
        assertEquals(pending, outbox.pending())
        assertTrue(cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
        val restartedCache = OfflineReadCache(storage, account)
        val restarted = ExploreStateStore(account, api, restartedCache, outbox)
        assertTrue(restartedCache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
        assertEquals(null, restartedCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()))
        assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, restarted.loadCached("ed").freshness)
        api.handler = { known ->
            assertEquals(null, known)
            ExploreStateFetch.NotModified
        }
        assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, restarted.refresh("ed").freshness)
        assertEquals(InkState.GHOST, restarted.recompute().state.inkStateOf("pending-place"))
        api.handler = { known ->
            assertEquals(null, known)
            ExploreStateFetch.Updated(ExploreStateDto("ed", "after", emptyList()))
        }
        val recovered = restarted.refresh("ed")
        assertEquals("after", recovered.serverRevision)
        assertEquals(InkState.GHOST, recovered.state.inkStateOf("private-place"))
        assertEquals(InkState.WANT, recovered.state.inkStateOf("pending-place"))
        assertEquals(pending, outbox.pending())
        assertFalse(OfflineReadCache(storage, account).privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
    }

    @Test
    fun historyDenialRetiresTheSharedExploreSnapshot() = runTest {
        val cache = OfflineReadCache(TestCacheStorage(), "history-denied")
        val outbox = OfflineOutbox(MapSettingsFake(), "history-denied")
        val stateApi = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "live", emptyList())) }
        val api = object : TravelDataApi by stateApi {
            override suspend fun exploreHistory(revision: String, offset: Int, limit: Int): io.tripventory.shared.api.ExploreHistoryDto {
                throw io.tripventory.compose.ApiCallException(401, "Unauthorized")
            }
        }
        val store = ExploreStateStore("history-denied", api, cache, outbox)
        assertEquals("live", store.refresh("ed").historyRevision)
        store.enqueueWant("pending-place", WantAction.SET)
        val pending = outbox.pending()
        assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, store.ensureFullHistory().freshness)
        assertEquals(null, store.snapshot.value.historyRevision)
        assertTrue(cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
        assertEquals(pending, outbox.pending())
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf("pending-place"))
    }

    @Test
    fun accountEpochRetirementDiscardsLateExploreResponse() = runTest {
        val storage = TestCacheStorage()
        val cache = OfflineReadCache(storage, "epoch")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val api = FakeExploreApi {
            entered.complete(Unit)
            release.await()
            ExploreStateFetch.Updated(ExploreStateDto("ed", "late", emptyList()))
        }
        val store = ExploreStateStore("epoch", api, cache, OfflineOutbox(MapSettingsFake(), "epoch"))
        val pending = async { store.refresh("ed") }
        entered.await()
        cache.clearAll()
        release.complete(Unit)
        assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, pending.await().freshness)
        assertEquals(null, cache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()))
    }

    @Test
    fun `browser fetch Error preserves cached Explore state and a later read recovers`() = runTest {
        val storage = TestCacheStorage()
        val account = "acct-fetch-error"
        val api = FakeExploreApi {
            ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-1", emptyList()))
        }
        val store = ExploreStateStore(account, api, OfflineReadCache(storage, account), OfflineOutbox(MapSettingsFake(), account))
        assertEquals(ExploreFreshness.FRESH, store.refresh("ed-1").freshness)

        // Ktor Wasm's commonFetch resumes with Error("Fail to fetch", JsError(...)).
        api.handler = { throw Error("Fail to fetch") }
        val offline = store.refresh("ed-1")
        assertEquals(ExploreFreshness.STALE_OFFLINE, offline.freshness)
        assertEquals("rev-1", offline.serverRevision)
        assertEquals("Fail to fetch", offline.lastError)

        for (unexpected in listOf(Error("unexpected engine error"), AssertionError("Fail to fetch"))) {
            api.handler = { throw unexpected }
            assertTrue(assertFailsWith<Error> { store.refresh("ed-1") } === unexpected)
        }

        val cancelled = kotlinx.coroutines.CancellationException("route left")
        api.handler = { throw cancelled }
        assertTrue(assertFailsWith<kotlinx.coroutines.CancellationException> { store.refresh("ed-1") } === cancelled)

        api.handler = { ExploreStateFetch.NotModified }
        assertEquals(ExploreFreshness.FRESH, store.refresh("ed-1").freshness)
        assertEquals("rev-1", store.snapshot.value.serverRevision)
        assertEquals(null, store.snapshot.value.lastError)
    }

    @Test
    fun `browser fetch Error ends history loading and permits an explicit retry`() = runTest {
        val account = "acct-history-fetch-error"
        val stateApi = FakeExploreApi {
            ExploreStateFetch.Updated(ExploreStateDto("ed-1", "rev-1", emptyList()))
        }
        var shouldFail = true
        val api = object : TravelDataApi by stateApi {
            override suspend fun exploreHistory(revision: String, offset: Int, limit: Int): io.tripventory.shared.api.ExploreHistoryDto {
                if (shouldFail) throw Error("Fail to fetch")
                return io.tripventory.shared.api.ExploreHistoryDto("ed-1", revision, emptyList(), null)
            }
        }
        val store = ExploreStateStore(account, api, OfflineReadCache(TestCacheStorage(), account), OfflineOutbox(MapSettingsFake(), account))
        assertEquals("rev-1", store.refresh("ed-1").historyRevision)

        val failed = store.ensureFullHistory()
        assertFalse(failed.historyLoading)
        assertFalse(failed.historyLoaded)
        assertEquals("Fail to fetch", failed.historyError)

        shouldFail = false
        val restored = store.ensureFullHistory(forceRetry = true)
        assertFalse(restored.historyLoading)
        assertTrue(restored.historyLoaded)
        assertEquals(null, restored.historyError)
    }

    @Test
    fun `offline failure, edition mismatch, and quota exceeded surface explicit stale labels`() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        var shouldFail = false
        var edition = "ed-1"
        val api = FakeExploreApi {
            if (shouldFail) throw RuntimeException("offline")
            ExploreStateFetch.Updated(ExploreStateDto(edition, "rev-$edition", emptyList()))
        }
        val store = ExploreStateStore("acct-1", api, OfflineReadCache(storage, "acct-1"), OfflineOutbox(settings, "acct-1"))

        assertEquals(ExploreFreshness.FRESH, store.refresh("ed-1").freshness)

        // Offline refresh keeps cached state and labels stale.
        shouldFail = true
        val offlineSnap = store.refresh("ed-1")
        assertEquals(ExploreFreshness.STALE_OFFLINE, offlineSnap.freshness)
        assertTrue(offlineSnap.isStale)
        assertEquals("rev-ed-1", offlineSnap.serverRevision)

        // Edition mismatch triggers stale edition label when local catalogue is still on ed-1.
        shouldFail = false
        edition = "ed-2"
        val mismatchSnap = store.refresh("ed-1")
        assertEquals(ExploreFreshness.STALE_EDITION_MISMATCH, mismatchSnap.freshness)
        assertTrue(mismatchSnap.editionMismatch)
        assertEquals(null, mismatchSnap.historyRevision)

        // Quota exceeded during cache save keeps refreshed state in memory without crashing.
        storage.failWithQuota = true
        edition = "ed-3"
        val quotaSnap = store.refresh("ed-3")
        assertEquals(ExploreFreshness.STALE_QUOTA_EXCEEDED, quotaSnap.freshness)
        assertTrue(quotaSnap.quotaExceeded)
        assertEquals("rev-ed-3", quotaSnap.serverRevision)
        assertEquals("rev-ed-3", quotaSnap.historyRevision)
    }

    @Test
    fun `offline retry, chained want mutations, and conflict recovery work end to end`() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        val outbox = OfflineOutbox(settings, "acct-1")
        val placeId = "11111111-1111-4111-8111-111111111111"

        var attempts = 0
        var serverIntentRev = "0"
        val engine = MockEngine { req ->
            attempts++
            if (attempts == 1) {
                // First attempt hits transient 503 -> retryable failure, mutation stays pending.
                respond("temporary error", HttpStatusCode.ServiceUnavailable)
            } else {
                val body = (req.body as TextContent).text
                if ("\"expectedIntentRevision\":\"$serverIntentRev\"" in body) {
                    serverIntentRev = if (serverIntentRev == "0") "rev-1" else "rev-2"
                    respond(
                        """{"intentRevision":"$serverIntentRev"}""",
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                } else {
                    respond(
                        """{"error":"Want intent changed"}""",
                        HttpStatusCode.Conflict,
                        headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                    )
                }
            }
        }
        val http = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) { json(json) }
        }
        val transport = KtorOfflineMutationTransport(http, "https://api.test", onMutationApplied = { mutation, body ->
            ExploreStateStore.onWantMutationApplied(outbox, mutation, body)
        })
        val syncEngine = OfflineSyncEngine(outbox, transport)
        val api = FakeExploreApi {
            ExploreStateFetch.Updated(
                ExploreStateDto(
                    "ed-1", "state-$serverIntentRev",
                    listOf(ExplorePlaceStateDto(placeId, ExplorePlaceStatus.GHOST, serverIntentRev, 0, emptyList())),
                )
            )
        }
        val store = ExploreStateStore("acct-1", api, OfflineReadCache(storage, "acct-1"), outbox, syncEngine)
        store.refresh("ed-1")

        // Queue SET then CLEAR offline on the same place.
        store.enqueueWant(placeId, WantAction.SET)
        assertEquals(InkState.WANT, store.snapshot.value.state.inkStateOf(placeId))
        store.enqueueWant(placeId, WantAction.CLEAR)
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf(placeId))

        // First sync hits 503 -> both remain queued.
        val firstSync = store.syncAndRefresh("ed-1")
        assertEquals(0, firstSync.applied)
        assertEquals(2, firstSync.remaining)

        // Second sync applies SET (rev-0 -> rev-1), advances chained CLEAR to rev-1, then applies CLEAR (rev-1 -> rev-2).
        val secondSync = store.syncAndRefresh("ed-1")
        assertEquals(2, secondSync.applied)
        assertEquals(0, secondSync.conflicts)
        assertEquals(0, secondSync.remaining)
        assertEquals("rev-2", store.snapshot.value.intentRevisionsByPlace[placeId])

        // Simulate multi-device conflict: server advances to rev-3 while client still has rev-2.
        val conflictMutation = store.enqueueWant(placeId, WantAction.SET)
        serverIntentRev = "rev-3"
        val conflictSync = store.syncAndRefresh("ed-1")
        assertEquals(1, conflictSync.conflicts)
        assertEquals(1, store.snapshot.value.conflicts.size)
        assertEquals(MutationState.CONFLICT, store.snapshot.value.conflicts.single().state)
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf(placeId), "Conflicted Want is held back")

        // Explicit conflict recovery: refresh latest revision and re-queue.
        store.retryConflictWithLatestRevision(conflictMutation.clientMutationId, "ed-1")
        val updatedEnv = json.decodeFromString(WantMutationEnvelope.serializer(), outbox.pending().single().payloadJson)
        assertEquals("rev-3", updatedEnv.wantMutation.expectedIntentRevision)
        assertEquals(MutationState.PENDING, outbox.pending().single().state)

        // Next sync succeeds cleanly at rev-3.
        val recovered = store.syncAndRefresh("ed-1")
        assertEquals(1, recovered.applied)
        assertEquals(0, recovered.conflicts)
        assertEquals(0, recovered.remaining)
    }

    @Test
    fun `bulk undo restores original offline chronology and does not enqueue a new SET`() = runTest {
        val place = "place"
        val api = FakeExploreApi {
            ExploreStateFetch.Updated(ExploreStateDto("ed", "rev", listOf(
                ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "1", 0, emptyList(),
                    WantEpisodeDto("original", place, "2026-01-01T10:00:00Z")),
            )))
        }
        val outbox = OfflineOutbox(MapSettingsFake(), "undo")
        val store = ExploreStateStore("undo", api, OfflineReadCache(TestCacheStorage(), "undo"), outbox)
        store.refresh()
        val session = ExploreActionSession(store, this)
        session.selected = setOf(place)
        val before = store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single()
        session.applyBulk(WantAction.CLEAR)
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf(place))
        val operation = outbox.pending().single().clientMutationId
        session.undo()
        assertEquals(before, store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single())
        val undo = json.decodeFromString(WantMutationEnvelope.serializer(), outbox.pending().last().payloadJson).wantMutation
        assertEquals(WantAction.UNDO, undo.action)
        assertEquals(operation, undo.episodeId)
        assertTrue(session.undoSteps.isEmpty())
    }

    @Test
    fun `bulk undo after acknowledged clear restores canonical previous episode offline`() = runTest {
        val place = "place"
        val original = WantEpisodeDto("original", place, "2026-01-01T10:00:00Z")
        var state = ExploreStateDto("ed", "rev-1", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "1", 0, emptyList(), original),
        ))
        val api = FakeExploreApi { ExploreStateFetch.Updated(state) }
        val outbox = OfflineOutbox(MapSettingsFake(), "ack-undo")
        val engine = OfflineSyncEngine(outbox) { item ->
            val payload = json.decodeFromString(WantMutationEnvelope.serializer(), item.payloadJson).wantMutation
            if (payload.action == WantAction.CLEAR) {
                outbox.advanceChainedWantRevision(item.clientMutationId, "2", WantUndoContextDto(previous = original))
                state = ExploreStateDto("ed", "rev-2", listOf(
                    ExplorePlaceStateDto(place, ExplorePlaceStatus.GHOST, "2", 0, emptyList()),
                ))
                MutationSendResult.Applied
            } else MutationSendResult.RetryableFailure("offline")
        }
        val store = ExploreStateStore("ack-undo", api, OfflineReadCache(TestCacheStorage(), "ack-undo"), outbox, engine)
        store.refresh()
        val session = ExploreActionSession(store, this)
        session.selected = setOf(place)
        session.applyBulk(WantAction.CLEAR)
        val originalOperation = session.undoSteps.single().operationId
        assertTrue(outbox.pending().isEmpty())
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf(place))
        session.undo()
        val queued = outbox.pending().single()
        val payload = json.decodeFromString(WantMutationEnvelope.serializer(), queued.payloadJson).wantMutation
        assertEquals("2", payload.expectedIntentRevision)
        assertEquals(originalOperation, payload.episodeId)
        assertEquals(original, payload.undoContext?.previous)
        assertEquals("original", store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)

        // A refresh from another device after the queued undo must not hide that newer episode.
        val newer = WantEpisodeDto("newer", place, "2026-12-01T10:00:00Z")
        state = ExploreStateDto("ed", "rev-3", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "3", 0, emptyList(), newer),
        ))
        store.refresh()
        assertEquals("newer", store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)
        assertTrue(place in store.snapshot.value.uncertainPlaces)
        outbox.markConflict(queued.clientMutationId, "stale")
        store.recompute()
        assertFailsWith<IllegalArgumentException> { store.retryConflictWithLatestRevision(queued.clientMutationId) }
    }

    @Test
    fun `successful post followed by failed get retains acknowledged intent and causal revision`() = runTest {
        val place = "place"
        var failGet = false
        var state = ExploreStateDto("ed", "before", emptyList())
        val api = FakeExploreApi {
            if (failGet) error("offline")
            ExploreStateFetch.Updated(state)
        }
        val outbox = OfflineOutbox(MapSettingsFake(), "ack-get")
        val original = WantEpisodeDto("canonical", place, "2026-05-01T10:00:00Z")
        val engine = OfflineSyncEngine(outbox) { item ->
            outbox.advanceChainedWantRevision(item.clientMutationId, "1",
                WantUndoContextDto(createdEpisodeId = original.episodeId), WantAppliedIntentDto(place, original))
            failGet = true
            MutationSendResult.Applied
        }
        val store = ExploreStateStore("ack-get", api, OfflineReadCache(TestCacheStorage(), "ack-get"), outbox, engine)
        store.refresh()
        val queued = store.enqueueWant(place, WantAction.SET)
        store.syncAndRefresh()
        assertTrue(outbox.pending().isEmpty())
        assertEquals("canonical", store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)
        assertEquals("1", store.snapshot.value.intentRevisionsByPlace[place])
        assertTrue(store.snapshot.value.isStale)
        assertEquals("before", store.snapshot.value.serverRevision)
        assertEquals(setOf(queued.clientMutationId), store.eligibleUndoOperations(mapOf(queued.clientMutationId to place)))

        failGet = false
        state = ExploreStateDto("ed", "newer", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.GHOST, "2", 0, emptyList()),
        ))
        store.refresh()
        assertEquals(InkState.GHOST, store.snapshot.value.state.inkStateOf(place))
        assertTrue(outbox.acknowledgedWantChanges().isEmpty())
    }

    @Test
    fun `acknowledgement survives restart and is retired only after persisted refresh`() = runTest {
        val place = "place"
        val settings = MapSettingsFake()
        val storage = TestCacheStorage()
        val original = WantEpisodeDto("canonical", place, "2026-05-01T10:00:00Z")
        var failGet = false
        var server = ExploreStateDto("ed", "before", emptyList())
        val api = FakeExploreApi {
            if (failGet) error("offline")
            ExploreStateFetch.Updated(server)
        }
        val outbox = OfflineOutbox(settings, "restart")
        val engine = OfflineSyncEngine(outbox) { item ->
            outbox.advanceChainedWantRevision(item.clientMutationId, "1",
                WantUndoContextDto(createdEpisodeId = original.episodeId), WantAppliedIntentDto(place, original))
            failGet = true
            MutationSendResult.Applied
        }
        val store = ExploreStateStore("restart", api, OfflineReadCache(storage, "restart"), outbox, engine)
        store.refresh()
        store.enqueueWant(place, WantAction.SET)
        store.syncAndRefresh()
        assertTrue(outbox.pending().isEmpty())
        val restartedOutbox = OfflineOutbox(settings, "restart")
        val restarted = ExploreStateStore("restart", api, OfflineReadCache(storage, "restart"), restartedOutbox)
        restarted.loadCached()
        assertEquals("canonical", restarted.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)
        assertEquals("1", restarted.snapshot.value.intentRevisionsByPlace[place])
        assertTrue(restartedOutbox.pending().isEmpty())
        assertTrue(OfflineOutbox(settings, "other-account").acknowledgedWantChanges().isEmpty())
        failGet = false
        server = ExploreStateDto("ed", "after", listOf(ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "1", 0, emptyList(), original)))
        storage.failWithQuota = true
        restarted.refresh()
        assertEquals(1, OfflineOutbox(settings, "restart").acknowledgedWantChanges().size)
        storage.failWithQuota = false
        storage.discardOnPersistence = true
        restarted.refresh()
        assertEquals(1, OfflineOutbox(settings, "restart").acknowledgedWantChanges().size)
        storage.discardOnPersistence = false
        api.handler = { ExploreStateFetch.NotModified }
        restarted.refresh()
        assertTrue(OfflineOutbox(settings, "restart").acknowledgedWantChanges().isEmpty())
        val restored = ExploreStateStore("restart", api, OfflineReadCache(storage, "restart"), OfflineOutbox(settings, "restart"))
        restored.loadCached()
        assertEquals("canonical", restored.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)
    }

    @Test
    fun `bulk enqueue projects independent places together`() = runTest {
        val api = FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "rev", emptyList())) }
        val settings = MapSettingsFake()
        val outbox = OfflineOutbox(settings, "batch")
        val store = ExploreStateStore("batch", api, OfflineReadCache(TestCacheStorage(), "batch"), outbox)
        store.refresh()
        val session = ExploreActionSession(store, this)
        session.selected = (1..200).map { "place-$it" }.toSet()
        session.applyBulk(WantAction.SET)
        assertEquals(200, outbox.pending().size)
        assertEquals(200, session.undoSteps.size)
        assertTrue(session.selected.all { store.snapshot.value.state.project(it).hasOpenWant })
    }

    @Test
    fun `acknowledged undo is pruned when a later device revision is known`() = runTest {
        val place = "place"
        var state = ExploreStateDto("ed", "rev-1", emptyList())
        val api = FakeExploreApi { ExploreStateFetch.Updated(state) }
        val outbox = OfflineOutbox(MapSettingsFake(), "stale-undo")
        val store = ExploreStateStore("stale-undo", api, OfflineReadCache(TestCacheStorage(), "stale-undo"), outbox)
        store.refresh()
        val original = store.enqueueWant(place, WantAction.SET)
        outbox.advanceChainedWantRevision(original.clientMutationId, "2", WantUndoContextDto(createdEpisodeId = "original"))
        outbox.remove(original.clientMutationId)
        state = ExploreStateDto("ed", "rev-3", listOf(
            ExplorePlaceStateDto(place, ExplorePlaceStatus.WANT, "3", 0, emptyList(),
                WantEpisodeDto("newer", place, "2026-12-01T10:00:00Z")),
        ))
        store.refresh()
        assertTrue(store.eligibleUndoOperations(mapOf(original.clientMutationId to place)).isEmpty())
        assertFailsWith<IllegalArgumentException> {
            store.enqueueWant(place, WantAction.UNDO, episodeId = original.clientMutationId)
        }
        assertTrue(outbox.pending().isEmpty())
        assertEquals("newer", store.snapshot.value.state.wantEpisodesByPlace.getValue(place).single().episodeId)
    }

    @Test
    fun `delete one of two visits uses cached visit timeline activity mapping without losing surviving Been`() = runTest {
        val storage = TestCacheStorage()
        val settings = MapSettingsFake()
        val cache = OfflineReadCache(storage, "acct-1")
        val outbox = OfflineOutbox(settings, "acct-1")
        val placeId = "place-2"

        cache.save(
            OfflineReadCache.KEY_VISIT_TIMELINE,
            ListSerializer(VisitTimelineEntryDto.serializer()),
            listOf(
                VisitTimelineEntryDto("v1", "DIRECT_VISIT", "act-1", placeId, "Place", "2024-01-01", "2024-01-01", "EXACT_DAY", "MANUAL_USER", "HIGH"),
                VisitTimelineEntryDto("v2", "DIRECT_VISIT", "act-2", placeId, "Place", "2025-01-01", "2025-01-01", "EXACT_DAY", "MANUAL_USER", "HIGH"),
            ),
        )
        val api = FakeExploreApi {
            ExploreStateFetch.Updated(
                ExploreStateDto(
                    "ed-1", "rev-1",
                    listOf(
                        ExplorePlaceStateDto(
                            placeId, ExplorePlaceStatus.INKED, "0", 2,
                            listOf(
                                ExploreEvidenceDto(placeId, "v1", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2024-01-01", "2024-01-01"),
                                ExploreEvidenceDto(placeId, "v2", ExploreEvidenceKind.VISIT, "EXACT_DAY", "2025-01-01", "2025-01-01"),
                            ),
                        )
                    ),
                )
            )
        }
        val store = ExploreStateStore("acct-1", api, cache, outbox)
        store.refresh("ed-1")

        outbox.enqueue(
            "ACTIVITY_SOFT_DELETE",
            json.encodeToString(SoftDeleteEnvelope.serializer(), SoftDeleteEnvelope(ActivitySoftDeletePayload("act-1"))),
            1_000L,
        )
        val snap = store.recompute("ed-1")
        assertTrue(snap.state.project(placeId).isBeen)
        assertEquals(1, snap.state.project(placeId).activeEvidenceCount)
        assertEquals(InkState.INKED, snap.state.inkStateOf(placeId))
    }
}
