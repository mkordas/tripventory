package io.tripventory.compose.explore

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.TextContent
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.KtorTravelDataApi
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.api.ExploreStateFetch
import io.tripventory.shared.api.ExploreEvidenceDto
import io.tripventory.shared.api.ExploreEvidenceKind
import io.tripventory.shared.api.ExplorePlaceStateDto
import io.tripventory.shared.api.ExplorePlaceStatus
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private class QuickVisitLoginProvider : GoogleAuthProvider {
    override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("account-a"))
    var token = "token-a"
    var tokenLookups = 0
    override fun currentAccountOrNull() = loginGeneration.value?.let { GoogleAccount(it.subject, null, null) }
    override suspend fun restoreSession() = currentAccountOrNull()
    override suspend fun signIn(languageTag: String) = requireNotNull(currentAccountOrNull())
    override suspend fun signOut() { loginGeneration.value = null }
    override suspend fun accessTokenOrNull(): String { tokenLookups++; return token }
    override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?) = token
}

class ExploreQuickVisitAccountTest {
    private val detail = """{"id":"place","entityType":"ATTRACTION","name":"Test arch","lifecycleStatus":"ACTIVE"}"""
    private val visit = """{"id":"visit","activityId":"activity","geoEntityId":"place","placeName":"Test arch","precision":"UNKNOWN","source":"MANUAL","rowVersion":1}"""
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, "application/json")

    @Test
    fun quickVisitDiscardsOldDetailForDifferentAccountSameSubjectReloginAndRevocation() = runTest {
        for (change in listOf("different-account", "same-subject-login", "read-revoked", "disconnect", "disconnect-reconnect")) {
            val provider = QuickVisitLoginProvider()
            var allowed = true
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val requests = mutableListOf<Pair<HttpMethod, String?>>()
            val engine = MockEngine { request ->
                requests += request.method to request.headers[HttpHeaders.Authorization]
                assertEquals("/api/v1/entities/place", request.url.encodedPath)
                entered.complete(Unit)
                release.await()
                respond(detail, headers = jsonHeaders)
            }
            val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
            try {
                val root = KtorTravelDataApi(http, "https://api.example.test", provider)
                val api = requireNotNull(root.forExploreQuickVisit("account-a") { allowed })
                var acted = false
                val result = async { runCatching { markFirstExploreVisit(api, "place", { acted = true }) { acted = true } } }
                entered.await()
                when (change) {
                    "different-account" -> {
                        provider.loginGeneration.value = GoogleLoginGeneration("account-b")
                        provider.token = "token-b"
                    }
                    "same-subject-login" -> {
                        provider.loginGeneration.value = GoogleLoginGeneration("account-a")
                        provider.token = "new-login-token"
                    }
                    "read-revoked" -> allowed = false
                    "disconnect" -> OfflineMode.browserOnline(false)
                    "disconnect-reconnect" -> {
                        OfflineMode.browserOnline(false)
                        OfflineMode.browserOnline(true)
                    }
                }
                release.complete(Unit)
                assertIs<CancellationException>(result.await().exceptionOrNull(), change)
                assertEquals(listOf<Pair<HttpMethod, String?>>(HttpMethod.Get to "Bearer token-a"), requests, change)
                assertFalse(acted, change)
                assertFalse(api.isExploreQuickVisitCurrent(), change)
            } finally { OfflineMode.browserOnline(true); http.close() }
        }
    }

    @Test
    fun knownOfflineCannotBindQuickVisitOrLookUpTokenOrTouchNetwork() = runTest {
        val provider = QuickVisitLoginProvider()
        var requests = 0
        val http = HttpClient(MockEngine { requests++; respond(detail, headers = jsonHeaders) })
        try {
            OfflineMode.browserOnline(false)
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            assertEquals(null, root.forExploreQuickVisit("account-a") { true })
            assertEquals(0, provider.tokenLookups)
            assertEquals(0, requests)
        } finally { OfflineMode.browserOnline(true); http.close() }
    }

    @Test
    fun currentQuickVisitUsesFirstVisitPostAndScopedRefreshWithoutSendingPendingWant() = runTest {
        val provider = QuickVisitLoginProvider()
        val requests = mutableListOf<String>()
        val refreshing = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val engine = MockEngine { request ->
            assertEquals("Bearer token-a", request.headers[HttpHeaders.Authorization])
            requests += request.method.value + " " + request.url.encodedPath
            when (request.url.encodedPath) {
                "/api/v1/entities/place" -> respond(detail, headers = jsonHeaders)
                "/api/v1/visits" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    val data = Json.decodeFromString<CreateVisitRequestDto>((request.body as TextContent).text)
                    assertEquals(CreateVisitRequestDto("place", "UNKNOWN", firstVisitOnly = true), data)
                    respond(visit, HttpStatusCode.Created, jsonHeaders)
                }
                "/api/v1/explore/state" -> {
                    refreshing.complete(Unit)
                    release.await()
                    respond("""{"catalogueEdition":"ed","revision":"after","places":[]}""", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            val api = requireNotNull(root.forExploreQuickVisit("account-a") { true })
            val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
            var sends = 0
            val sync = OfflineSyncEngine(outbox) { sends++; MutationSendResult.Applied }
            val store = ExploreStateStore("account-a",
                FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "before", emptyList())) },
                OfflineReadCache(TestCacheStorage(), "account-a"), outbox, sync)
            store.refresh()
            store.enqueueWant("other", WantAction.SET)
            val route = kotlinx.coroutines.Job()
            val session = ExploreActionSession(store, kotlinx.coroutines.CoroutineScope(coroutineContext + route), this)
            val reconciled = CompletableDeferred<Unit>()
            var saved = false
            session.launchVisit {
                session.quickVisit("place", api) { markFirstExploreVisit(api, "place", { error("Unexpected choice") }) { saved = true } }
                reconciled.complete(Unit)
            }
            refreshing.await()
            route.cancel()
            assertTrue(saved)
            release.complete(Unit)
            reconciled.await()
            assertFalse(session.failed)
            assertEquals("after", store.snapshot.value.serverRevision)
            assertEquals(0, sends)
            assertEquals(1, outbox.pending().size)
            assertEquals(listOf("GET /api/v1/entities/place", "POST /api/v1/visits", "GET /api/v1/explore/state"), requests)
        } finally { http.close() }
    }

    @Test
    fun sameOwner403ClearsPrivateProjectionAndColdOfflineStateUntilFullDurable200() = runTest {
        val provider = QuickVisitLoginProvider()
        var mode = "old"
        val headers = mutableListOf<String?>()
        val primary = ExploreRefusingStorage()
        val legacy = TestCacheStorage()
        val storage = MigratingStorage(primary, legacy)
        val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
        val cache = OfflineReadCache(storage, "account-a")
        val old = ExploreStateDto("ed", "old", listOf(
            ExplorePlaceStateDto("old-private-place", ExplorePlaceStatus.INKED, "0", 1, listOf(
                ExploreEvidenceDto("old-private-place", "old-visit", ExploreEvidenceKind.VISIT, "UNKNOWN"),
            ), null),
        ))
        val fresh = ExploreStateDto("ed", "fresh", emptyList())
        val engine = MockEngine { request ->
            assertEquals("/api/v1/explore/state", request.url.encodedPath)
            assertEquals("Bearer token-a", request.headers[HttpHeaders.Authorization])
            headers += request.headers[HttpHeaders.IfNoneMatch]
            when (mode) {
                "denied" -> respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
                "not-modified" -> respond("", HttpStatusCode.NotModified)
                else -> respond(Json.encodeToString(ExploreStateDto.serializer(), if (mode == "old") old else fresh),
                    headers = jsonHeaders)
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider)
            val first = ExploreStateStore("account-a", api, cache, outbox)
            assertEquals("old", first.refresh().serverRevision)
            assertEquals(InkState.INKED, first.snapshot.value.state.inkStateOf("old-private-place"))
            first.enqueueWant("unrelated", WantAction.SET)
            val pending = outbox.pending()
            // Actual primary marker write and old payload deletion both fail. The independent
            // Settings fallback marker must prevent a cold read from resurrecting the old payload.
            primary.rejectMarker = true
            primary.rejectRemoval = true
            mode = "denied"
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, first.refresh().freshness)
            assertEquals(emptySet(), first.snapshot.value.state.footprintBeenIds)
            assertEquals(emptyMap(), first.snapshot.value.state.wantEpisodesByPlace)
            assertEquals(pending, outbox.pending())
            assertTrue(cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
            val coldCache = OfflineReadCache(storage, "account-a")
            assertTrue(coldCache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
            assertEquals(null, coldCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()))
            assertIs<io.tripventory.shared.offline.store.LocalWriteResult.Failed>(
                coldCache.save(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer(), old))
            val cold = ExploreStateStore("account-a", api, coldCache, outbox)
            OfflineMode.browserOnline(false)
            val beforeOffline = headers.size
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, cold.loadCached().freshness)
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, cold.refresh().freshness)
            assertEquals(beforeOffline, headers.size)
            OfflineMode.browserOnline(true)

            mode = "not-modified"
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, cold.refresh().freshness)
            assertEquals(null, headers.last()) // no obsolete ETag
            assertTrue(coldCache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))

            mode = "fresh"
            // Fresh bytes alone cannot lift a refusal when the primary authorization marker fails.
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, cold.refresh().freshness)
            assertTrue(OfflineReadCache(storage, "account-a").privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
            primary.rejectMarker = false
            primary.rejectRemoval = false
            assertEquals("fresh", cold.refresh().serverRevision)
            assertFalse(OfflineReadCache(storage, "account-a").privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
            assertEquals(fresh, OfflineReadCache(storage, "account-a").load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()))
            assertEquals(pending, outbox.pending())
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, first.snapshot.value.freshness)
        } finally { OfflineMode.browserOnline(true); http.close() }
    }

    @Test
    fun oldAccount403CannotDenyExistingCacheAfterDifferentOrSameSubjectLoginSwitch() = runTest {
        for (next in listOf("account-b", "account-a")) {
            val provider = QuickVisitLoginProvider()
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            var calls = 0
            val old = ExploreStateDto("ed", "authorized", emptyList())
            val http = HttpClient(MockEngine {
                if (++calls == 1) respond(Json.encodeToString(ExploreStateDto.serializer(), old), headers = jsonHeaders)
                else {
                    entered.complete(Unit)
                    release.await()
                    respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
                }
            }) { expectSuccess = true; install(ContentNegotiation) { json() } }
            try {
                val storage = TestCacheStorage()
                val cache = OfflineReadCache(storage, "account-a")
                val api = KtorTravelDataApi(http, "https://api.example.test", provider)
                val store = ExploreStateStore("account-a", api, cache, OfflineOutbox(MapSettingsFake(), "account-a"))
                assertEquals("authorized", store.refresh().serverRevision)
                val stale = async { runCatching { store.refresh() } }
                entered.await()
                provider.loginGeneration.value = GoogleLoginGeneration(next)
                provider.token = "new-token"
                release.complete(Unit)
                assertIs<CancellationException>(stale.await().exceptionOrNull())
                assertFalse(cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
                assertEquals(old, OfflineReadCache(storage, "account-a").load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()))
                assertEquals(2, calls)
            } finally { http.close() }
        }
    }

    @Test
    fun confirmedVisitWithFailedRefreshRetriesOnlyReadAndNeverSendsSecondVisit() = runTest {
        val provider = QuickVisitLoginProvider()
        var failRefresh = true
        var postCount = 0
        var refreshCount = 0
        val engine = MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/entities/place" -> respond(detail, headers = jsonHeaders)
                "/api/v1/visits" -> { postCount++; respond(visit, HttpStatusCode.Created, jsonHeaders) }
                "/api/v1/explore/state" -> {
                    refreshCount++
                    if (failRefresh) respond("""{"status":503}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                    else respond("""{"catalogueEdition":"ed","revision":"after","places":[]}""", headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            val api = requireNotNull(root.forExploreQuickVisit("account-a") { true })
            val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
            val store = ExploreStateStore("account-a",
                FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "before", emptyList())) },
                OfflineReadCache(TestCacheStorage(), "account-a"), outbox)
            store.refresh()
            val session = ExploreActionSession(store, this)
            var callbacks = 0
            session.afterChange = { callbacks++ }
            session.quickVisit("place", api) { markFirstExploreVisit(api, "place", { error("Unexpected choice") }) {} }
            assertTrue(session.failed)
            assertTrue(session.savedAwaitingRefresh)
            assertTrue(session.canRetry)
            assertEquals(0, callbacks)
            assertEquals(1, postCount)
            failRefresh = false
            session.retryFailure()
            assertFalse(session.failed)
            assertFalse(session.savedAwaitingRefresh)
            assertEquals(1, postCount)
            assertEquals(2, refreshCount)
            assertEquals(1, callbacks)
        } finally { http.close() }
    }
    @Test
    fun detail403RetiresOneTapActionAndState403AfterAcknowledgementCannotRetryWrite() = runTest {
        for (denyDetail in listOf(true, false)) {
            val provider = QuickVisitLoginProvider()
            var postCount = 0
            var refreshCount = 0
            val http = HttpClient(MockEngine { request ->
                when (request.url.encodedPath) {
                    "/api/v1/entities/place" -> if (denyDetail)
                        respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
                        else respond(detail, headers = jsonHeaders)
                    "/api/v1/visits" -> { postCount++; respond(visit, HttpStatusCode.Created, jsonHeaders) }
                    "/api/v1/explore/state" -> {
                        refreshCount++
                        respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
                    }
                    else -> error("Unexpected request")
                }
            }) { expectSuccess = true; install(ContentNegotiation) { json() } }
            try {
                val root = KtorTravelDataApi(http, "https://api.example.test", provider)
                val cache = OfflineReadCache(TestCacheStorage(), "account-a")
                val api = requireNotNull(root.forExploreQuickVisit("account-a") {
                    !cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE)
                })
                val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
                val store = ExploreStateStore("account-a",
                    FakeExploreApi { ExploreStateFetch.Updated(ExploreStateDto("ed", "before", emptyList())) }, cache, outbox)
                store.refresh()
                val action = ExploreActionSession(store, this)
                var callbacks = 0
                action.afterChange = { callbacks++ }
                action.quickVisit("place", api) { markFirstExploreVisit(api, "place", { error("Unexpected choice") }) {} }
                assertTrue(action.failed)
                assertFalse(action.canRetry)
                assertEquals(!denyDetail, action.savedAwaitingRefresh)
                assertEquals(!denyDetail, cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
                assertEquals(if (denyDetail) 0 else 1, postCount)
                assertEquals(if (denyDetail) 0 else 1, refreshCount)
                assertEquals(0, callbacks)
                action.retryFailure()
                assertEquals(if (denyDetail) 0 else 1, postCount)
                assertTrue(outbox.pending().isEmpty())
            } finally { http.close() }
        }
    }

    @Test
    fun coalescedDenialAndGrantCannotReauthorizeAnOlderInMemoryStoreProjection() = runTest {
        val provider = QuickVisitLoginProvider()
        var mode = "old"
        val http = HttpClient(MockEngine {
            if (mode == "denied") respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
            else respond(Json.encodeToString(ExploreStateDto.serializer(), ExploreStateDto("ed", mode, emptyList())),
                headers = jsonHeaders)
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", provider)
            val cache = OfflineReadCache(TestCacheStorage(), "account-a")
            val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
            val active = ExploreStateStore("account-a", api, cache, outbox)
            val offscreen = ExploreStateStore("account-a", api, cache, outbox)
            assertEquals("old", active.refresh().serverRevision)
            assertEquals("old", offscreen.loadCached().serverRevision)
            mode = "denied"
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, active.refresh().freshness)
            mode = "fresh"
            assertEquals("fresh", active.refresh().serverRevision)
            assertFalse(cache.privateReadDenied(OfflineReadCache.KEY_EXPLORE_STATE))
            // The retained state predates the revocation even though the marker has now cleared.
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, offscreen.snapshot.value.freshness)
            assertEquals("fresh", offscreen.loadCached().serverRevision)
        } finally { http.close() }
    }

    @Test
    fun sameRevisionRegrantCannotPublishRetainedClosedHistoryAndDeniedConflictCannotSend() = runTest {
        val provider = QuickVisitLoginProvider()
        var denied = false
        var sends = 0
        var callbacks = 0
        var holdHistory = true
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldEpisode = io.tripventory.shared.api.WantEpisodeDto("old", "place",
            "2021-01-01T00:00:00Z", closedAt = "2022-01-01T00:00:00Z")
        val freshEpisode = oldEpisode.copy(episodeId = "fresh")
        val http = HttpClient(MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/v1/explore/state" -> if (denied) respond("""{"status":403}""", HttpStatusCode.Forbidden, jsonHeaders)
                    else respond(Json.encodeToString(ExploreStateDto.serializer(), ExploreStateDto("ed", "same", emptyList())),
                        headers = jsonHeaders)
                "/api/v1/explore/state/history" -> {
                    val episode = if (holdHistory) {
                        entered.complete(Unit)
                        release.await()
                        oldEpisode
                    } else freshEpisode
                    val page = io.tripventory.shared.api.ExploreHistoryDto("ed", "same",
                        listOf(io.tripventory.shared.api.ExploreHistoryEntryDto(intent = episode)))
                    respond(Json.encodeToString(io.tripventory.shared.api.ExploreHistoryDto.serializer(), page), headers = jsonHeaders)
                }
                else -> error("Unexpected request")
            }
        }) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val cache = OfflineReadCache(TestCacheStorage(), "account-a")
            val outbox = OfflineOutbox(MapSettingsFake(), "account-a")
            val store = ExploreStateStore("account-a",
                KtorTravelDataApi(http, "https://api.example.test", provider), cache, outbox,
                syncEngine = OfflineSyncEngine(outbox) { sends++; MutationSendResult.Applied })
            val old = requireNotNull(store.refresh().closedHistoryAccess())
            assertTrue(eligibleEntityHistory(old, "same", store.snapshot.value))
            val history = async { runCatching { store.closedHistory("place", "same") } }
            entered.await()
            val mutation = store.enqueueWant("place", WantAction.SET)
            outbox.markConflict(mutation.clientMutationId, "stale")
            store.enqueueWant("other", WantAction.SET)
            val original = outbox.pending()
            val session = ExploreActionSession(store, this).apply { afterChange = { callbacks++ } }
            val queuedScheduler = kotlinx.coroutines.test.TestCoroutineScheduler()
            val queuedJob = kotlinx.coroutines.SupervisorJob()
            val queuedScope = kotlinx.coroutines.CoroutineScope(queuedJob + kotlinx.coroutines.test.StandardTestDispatcher(queuedScheduler))
            val queuedSession = ExploreActionSession(store, queuedScope)
            var queuedCallbackRan = false
            queuedSession.launch { queuedCallbackRan = true }
            denied = true
            session.retry(mutation.clientMutationId)
            assertEquals(ExploreFreshness.AUTHORIZATION_DENIED, store.snapshot.value.freshness)
            assertEquals(original, outbox.pending())
            assertEquals(0, sends)
            assertEquals(0, callbacks)
            assertFalse(session.canRetry)
            session.want("third", WantAction.SET)
            assertEquals(original, outbox.pending())
            assertEquals(0, sends)
            denied = false
            val fresh = store.refresh()
            val access = requireNotNull(fresh.closedHistoryAccess())
            assertEquals(old.revision, access.revision)
            assertFalse(old == access)
            assertFalse(eligibleEntityHistory(old, "same", fresh))
            assertTrue(guardedEntityClosedHistory(listOf(oldEpisode), old, fresh).isEmpty())
            release.complete(Unit)
            assertIs<CancellationException>(history.await().exceptionOrNull())
            holdHistory = false
            val freshHistory = store.closedHistory("place", "same")
            assertTrue(eligibleEntityHistory(access, "same", store.snapshot.value))
            assertEquals(listOf(freshEpisode), guardedEntityClosedHistory(freshHistory, access, store.snapshot.value))
            queuedScheduler.runCurrent()
            queuedJob.cancel()
            assertFalse(queuedCallbackRan)
            // A callback retained by the old UI is not a new authorized submission.
            session.launch { session.want("old-callback", WantAction.SET) }
            session.want("old-direct", WantAction.SET)
            assertEquals(original, outbox.pending())
            assertEquals(0, sends)
        } finally { release.complete(Unit); http.close() }
    }

    @Test
    fun loginChangeDuringDurableExploreGrantCannotClearRefusal() = runTest {
        for (pauseOn in 1..2) {
        val storage = ExploreGrantGateStorage()
        val key = OfflineReadCache.KEY_EXPLORE_STATE
        val cache = OfflineReadCache(storage, "account-a")
        val refusal = cache.beginPrivateRead(key)
        cache.resolvePrivateRead(key, refusal, false, listOf(key))
        var sameLogin = true
        storage.pauseOn = pauseOn
        val grant = cache.beginPrivateRead(key)
        val result = async { cache.grantExploreState(grant, ExploreStateDto("ed", "fresh", emptyList())) { sameLogin } }
        storage.entered.await()
        sameLogin = false
        storage.release.complete(Unit)
        assertFalse(result.await())
        assertTrue(cache.privateReadDenied(key))
        val cold = OfflineReadCache(storage, "account-a")
        assertTrue(cold.privateReadDenied(key))
        assertEquals(null, cold.load(key, ExploreStateDto.serializer()))
        }
    }
}

private class ExploreGrantGateStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    var pauseOn = 0
    private var calls = 0
    val entered = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
    override suspend fun awaitPersistence() {
        if (pauseOn > 0 && ++calls == pauseOn) { pauseOn = 0; entered.complete(Unit); release.await() }
    }
}

private class ExploreRefusingStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    var rejectMarker = false
    var rejectRemoval = false
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) {
        if (rejectMarker && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) error("marker refused")
        map[key] = value
    }
    override fun remove(key: String) {
        if (rejectRemoval && key.contains(OfflineReadCache.KEY_EXPLORE_STATE)) error("remove refused")
        map.remove(key)
    }
}
