package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class KtorBoardingPassLoginTest {
    private class Provider : GoogleAuthProvider {
        override val loginGeneration = MutableStateFlow<GoogleLoginGeneration?>(GoogleLoginGeneration("same-subject"))
        var token = "old-token"
        var onAccess: suspend () -> String? = { token }
        var onRefresh: suspend () -> String? = { token }
        override fun currentAccountOrNull() = loginGeneration.value?.let { GoogleAccount(it.subject, null, null) }
        override suspend fun restoreSession() = currentAccountOrNull()
        override suspend fun signIn(languageTag: String): GoogleAccount {
            loginGeneration.value = GoogleLoginGeneration("same-subject")
            return requireNotNull(currentAccountOrNull())
        }
        override suspend fun signOut() { loginGeneration.value = null }
        override suspend fun accessTokenOrNull() = onAccess()
        override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?) = onRefresh()
        suspend fun relogin() { signOut(); signIn(); token = "new-login-token" }
    }
    private val csv = "Date,From,To,Flight_Number\n2025-03-14,KRK,WAW,LO3912\n"

    @Test
    fun `same-subject new login during initial token lookup cannot send old scanned rows`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = { entered.complete(Unit); proceed.await(); provider.token }
        var requests = 0
        val engine = MockEngine { requests++; error("No request belongs to a different login") }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            val old = assertNotNull(provider.loginGeneration.value)
            val api = assertNotNull(root.forBoardingPassLogin(old))
            val result = async { runCatching { api.previewFlightCsv(csv) } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(result.await().exceptionOrNull())
            assertEquals(0, requests)
            assertNull(root.forBoardingPassLogin(old))
            assertNull(api.forBoardingPassLogin(assertNotNull(provider.loginGeneration.value)),
                "A previously scoped import client cannot be rebound to a different login")
        } finally { http.close() }
    }

    @Test
    fun `unauthorized old import cannot refresh into another login of the same subject`() = runTest {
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
            val api = assertNotNull(KtorTravelDataApi(http, "https://api.example.test", provider)
                .forBoardingPassLogin(assertNotNull(provider.loginGeneration.value)))
            val stale = async { runCatching { api.previewFlightCsv(csv) } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(stale.await().exceptionOrNull())
            assertEquals(listOf<String?>("Bearer old-token"), requests)
        } finally { http.close() }
    }

    @Test
    fun `rotation in same login may retry but a response after relogin is not published`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        val requests = mutableListOf<String?>()
        provider.onRefresh = { "rotated-token".also { provider.token = it } }
        val engine = MockEngine { request ->
            requests += request.headers[HttpHeaders.Authorization]
            assertEquals("/api/v1/imports/flights/csv/preview", request.url.encodedPath)
            if (requests.size == 1) respond("""{"status":401}""", HttpStatusCode.Unauthorized,
                headersOf(HttpHeaders.ContentType, "application/problem+json"))
            else {
                if (requests.size == 3) { entered.complete(Unit); proceed.await() }
                respond("""{"batchId":"synthetic-preview","status":"DRAFT","rows":[]}""",
                    headers = headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = assertNotNull(KtorTravelDataApi(http, "https://api.example.test", provider)
                .forBoardingPassLogin(assertNotNull(provider.loginGeneration.value)))
            assertEquals("synthetic-preview", api.previewFlightCsv(csv).batchId)
            val stale = async { runCatching { api.previewFlightCsv(csv) } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(stale.await().exceptionOrNull())
            assertIs<CancellationException>(runCatching { api.commitFlightCsv("synthetic-preview") }.exceptionOrNull())
            assertEquals(listOf<String?>("Bearer old-token", "Bearer rotated-token", "Bearer rotated-token"), requests)
        } finally { http.close() }
    }
}
