package io.tripventory.compose.story

import io.tripventory.compose.platform.StoryAudioAdmission
import io.tripventory.compose.platform.StoryPermissionSlot
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.compose.AccountBoundTokens
import io.tripventory.compose.GoogleAccount
import io.tripventory.compose.GoogleAuthProvider
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.compose.KtorTravelDataApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class StoryScopeTest {
    private class Provider : GoogleAuthProvider {
        override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("same-subject"))
        var token = "old-token"
        var demo = false
        var onAccess: suspend () -> String? = { token }
        var onRefresh: suspend () -> String? = { token }
        override fun currentAccountOrNull() = loginGeneration.value?.let { GoogleAccount(it.subject, null, null, isDemo = demo) }
        override suspend fun restoreSession() = currentAccountOrNull()
        override suspend fun signIn(languageTag: String): GoogleAccount {
            loginGeneration.value = GoogleLoginGeneration("same-subject")
            return requireNotNull(currentAccountOrNull())
        }
        override suspend fun signOut() { loginGeneration.value = null }
        override suspend fun accessTokenOrNull() = onAccess()
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?) = onRefresh()
        suspend fun relogin() { signOut(); signIn(); token = "new-login-token" }
        fun scope() = StoryScope(this, loginGeneration.value, "same-subject")
    }

    @Test
    fun `voice entry is a one-shot intent of the rendered login not a retained route flag`() = runTest {
        val provider = Provider()
        val old = provider.scope()
        assertTrue(old.requestVoiceEntry())
        provider.relogin()
        val fresh = provider.scope()
        // The route still carries startVoice=true, but no new login's gesture exists.
        assertFalse(automaticStoryVoiceStart(startVoice = true, scope = old))
        assertFalse(old.requestVoiceEntry())
        assertFalse(automaticStoryVoiceStart(startVoice = true, scope = fresh))
        assertTrue(fresh.requestVoiceEntry())
        assertTrue(automaticStoryVoiceStart(startVoice = true, scope = fresh))
        assertFalse(automaticStoryVoiceStart(startVoice = true, scope = fresh))
        assertTrue(fresh.requestVoiceEntry())
        assertFalse(automaticStoryVoiceStart(startVoice = false, scope = fresh))
        assertFalse(automaticStoryVoiceStart(startVoice = true, scope = fresh))
        assertTrue(automaticStoryVoiceStart(startVoice = true, scope = null))
    }

    @Test
    fun `bound demo story may read with exact token but never admit microphone`() = runTest {
        val provider = Provider().apply { demo = true }
        val generation = provider.loginGeneration.value
        val tokens = AccountBoundTokens(provider, "same-subject", generation)
        val scope = StoryScope(tokens, generation, "same-subject")
        assertTrue(scope.current())
        assertFalse(scope.canRecordVoice())
        assertFalse(scope.requestVoiceEntry())
        assertFalse(automaticStoryVoiceStart(startVoice = true, scope = scope))
        var retired = 0
        assertFalse(StoryAudioAdmission(scope::canRecordVoice).completePermission(true) { retired++ })
        assertEquals(1, retired)

        val requests = mutableListOf<String?>()
        val engine = MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("/api/v1/stories/status", request.url.encodedPath)
            respond("""{"available":false}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            // The scope must own the actual bound provider used by the root API.
            val api = KtorStoryApi(http, "https://api.example.test", tokens).forStoryScope(scope)
            assertFalse(api.status().available)
            provider.relogin()
            assertFalse(scope.current())
            assertFalse(scope.canRecordVoice())
            assertIs<CancellationException>(runCatching { api.status() }.exceptionOrNull())
            assertEquals(listOf<String?>("Bearer old-token"), requests)
        } finally { http.close() }
    }

    @Test
    fun `same-subject relogin during token lookup cannot send an old draft deletion`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = { entered.complete(Unit); proceed.await(); provider.token }
        var requests = 0
        val engine = MockEngine { requests++; error("Wrong login must not get a request") }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorStoryApi(http, "https://api.example.test", provider)
            val old = provider.scope()
            val api = root.forStoryScope(old)
            val reply = async { runCatching { api.deleteDraft("old-draft") } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(reply.await().exceptionOrNull())
            assertEquals(0, requests)
            assertFalse(old.current())
            assertFailsWith<IllegalStateException> { api.forStoryScope(provider.scope()) }
        } finally { http.close() }
    }

    @Test
    fun `unauthorized old draft cannot retry with the next login token`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onRefresh = { entered.complete(Unit); proceed.await(); provider.token }
        val requests = mutableListOf<String?>()
        val engine = MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            respond("""{"status":401}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/problem+json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = KtorStoryApi(http, "https://api.example.test", provider).forStoryScope(provider.scope())
            val reply = async { runCatching { api.deleteDraft("old-draft") } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(reply.await().exceptionOrNull())
            assertEquals(listOf<String?>("Bearer old-token"), requests)
        } finally { http.close() }
    }

    @Test
    fun `old story autocomplete cannot send a private query under the next login`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = { entered.complete(Unit); proceed.await(); provider.token }
        var requests = 0
        val engine = MockEngine { requests++; error("Retired query must not reach transport") }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val scope = provider.scope()
            val reviewApi = assertNotNull(scope.reviewApi(KtorTravelDataApi(http, "https://api.example.test", provider)))
            val reply = async { runCatching { reviewApi.searchPlaces("Synthetic old query", "CITY") } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(reply.await().exceptionOrNull())
            assertEquals(0, requests)
        } finally { http.close() }
    }

    @Test
    fun `same-login refresh works but late old response and absent generation are rejected`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val requests = mutableListOf<String?>()
        provider.onRefresh = { "rotated-token".also { provider.token = it } }
        val engine = MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("/api/v1/stories/status", request.url.encodedPath)
            if (requests.size == 1) respond("""{"status":401}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/problem+json"))
            else {
                if (requests.size == 3) { entered.complete(Unit); proceed.await() }
                respond("""{"available":true}""", headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorStoryApi(http, "https://api.example.test", provider)
            val scope = provider.scope()
            val api = root.forStoryScope(scope)
            assertTrue(api.status().available)
            assertTrue(scope.current())
            val late = async { runCatching { api.status() } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(late.await().exceptionOrNull())
            assertEquals(listOf<String?>("Bearer old-token", "Bearer rotated-token", "Bearer rotated-token"), requests)
            val unavailable = root.forStoryScope(StoryScope(provider, null, "same-subject"))
            assertIs<CancellationException>(runCatching { unavailable.status() }.exceptionOrNull())
            assertEquals(3, requests.size)
        } finally { http.close() }
    }
    @Test
    fun `permission result held across same-subject login cannot admit old microphone`() = runTest {
        val provider = Provider()
        val admission = StoryAudioAdmission(provider.scope()::current)
        val permission = CompletableDeferred<Boolean>()
        val requested = CompletableDeferred<Unit>()
        var starts = 0
        var retired = 0
        val old = async {
            requested.complete(Unit)
            if (permission.await() && admission.completePermission(true) { retired++ }) starts++
        }
        requested.await()
        provider.relogin()
        permission.complete(true)
        old.await()
        assertEquals(0, starts)
        assertEquals(1, retired)
        val fresh = StoryAudioAdmission(provider.scope()::current)
        assertFalse(fresh.completePermission(false) { retired++ })
        assertTrue(fresh.completePermission(true) { retired++ })
        assertEquals(1, retired)
    }
    @Test
    fun `old registry result cannot consume recreated host permission and cancel holds slot`() {
        val slot = StoryPermissionSlot()
        val oldHost = Any()
        val newHost = Any()
        val oldOwner = Any()
        val newOwner = Any()
        val outcomes = mutableListOf<String>()
        assertTrue(slot.begin(oldHost, oldOwner) { outcomes += "old:$it" })
        slot.cancel(oldOwner)
        assertFalse(slot.begin(oldHost, newOwner) { outcomes += "premature:$it" })
        slot.retire(oldHost)
        assertTrue(slot.begin(newHost, newOwner) { outcomes += "new:$it" })
        slot.complete(oldHost, true)
        slot.retire(oldHost)
        assertFalse(slot.begin(newHost, oldOwner) { outcomes += "premature:$it" })
        assertTrue(outcomes.isEmpty())
        slot.complete(newHost, true)
        assertEquals(listOf("new:true"), outcomes)
        assertTrue(slot.begin(newHost, newOwner) { outcomes += "retired:$it" })
        slot.retire(newHost)
        assertEquals(listOf("new:true", "retired:false"), outcomes)
    }
    @Test
    fun `same host canceled permission holds slot only until its own result`() {
        val slot = StoryPermissionSlot()
        val host = Any()
        val canceledOwner = Any()
        val freshOwner = Any()
        val outcomes = mutableListOf<String>()
        assertTrue(slot.begin(host, canceledOwner) { outcomes += "canceled:$it" })
        slot.cancel(canceledOwner)
        assertFalse(slot.begin(host, freshOwner) { outcomes += "premature:$it" })
        slot.complete(host, true)
        assertTrue(outcomes.isEmpty())
        assertTrue(slot.begin(host, freshOwner) { outcomes += "fresh:$it" })
        slot.complete(host, false)
        assertEquals(listOf("fresh:false"), outcomes)
    }
}
