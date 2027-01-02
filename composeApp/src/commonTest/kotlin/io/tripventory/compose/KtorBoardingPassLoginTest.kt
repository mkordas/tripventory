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

    @Test
    fun `record country write cannot send after a held same-subject login changes`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = { entered.complete(Unit); proceed.await(); provider.token }
        var requests = 0
        val engine = MockEngine { requests++; error("Retired record owner must not send") }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorTravelDataApi(http, "https://api.example.test", provider)
            val api = assertNotNull(root.forBoardingPassLogin(assertNotNull(provider.loginGeneration.value)))
            val pending = async { runCatching { api.updateCountryCategoryPreferences(
                io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto(includedCategoryCodes = listOf("A"))) } }
            entered.await()
            provider.relogin()
            proceed.complete(Unit)
            assertIs<CancellationException>(pending.await().exceptionOrNull())
            assertEquals(0, requests)
        } finally { http.close() }
    }

    @Test
    fun `current record read definitive refusal is not automatically replayed`() = runTest {
        val provider = Provider()
        var refreshes = 0
        provider.onRefresh = { refreshes++; "rotated" }
        val requests = mutableListOf<String?>()
        val engine = MockEngine { request ->
            assertEquals("/api/v1/countries", request.url.encodedPath)
            requests += request.headers[HttpHeaders.Authorization]
            respond("""{"status":403}""", HttpStatusCode.Forbidden,
                headersOf(HttpHeaders.ContentType, "application/problem+json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val api = assertNotNull(KtorTravelDataApi(http, "https://api.example.test", provider)
                .forBoardingPassLogin(assertNotNull(provider.loginGeneration.value)))
            val denied = assertIs<ApiCallException>(runCatching { api.countriesProgress() }.exceptionOrNull())
            assertEquals(403, denied.statusCode)
            assertEquals(listOf<String?>("Bearer old-token"), requests)
            assertEquals(0, refreshes)
        } finally { http.close() }
    }

    @Test
    fun `country action losing its rendered authority during token lookup cannot send`() = runTest {
        val provider = Provider()
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        provider.onAccess = { entered.complete(Unit); proceed.await(); provider.token }
        val cache = io.tripventory.shared.offline.OfflineReadCache(io.tripventory.compose.autovisit.MapSettings(), "held-record-action")
        val key = io.tripventory.shared.offline.OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val progress = io.tripventory.shared.api.CountryProgressDto(0, emptyList(), emptyList())
        kotlin.test.assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), progress))
        val rendered = cache.privateReadRevocations.value
        var requests = 0
        val engine = MockEngine { request ->
            requests++
            assertEquals(io.ktor.http.HttpMethod.Put, request.method)
            assertEquals("/api/v1/countries/preferences", request.url.encodedPath)
            assertEquals("Bearer old-token", request.headers[HttpHeaders.Authorization])
            respond("""{"visitedCount":0,"categoryProgress":[],"countries":[]}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val http = HttpClient(engine) { expectSuccess = true; install(ContentNegotiation) { json() } }
        try {
            val root = KtorTravelDataApi(http, "https://api.example.test", provider).invalidateRegionalAfterWrites(cache)
            val sameLogin = assertNotNull(provider.loginGeneration.value)
            val old = assertNotNull(root.forRecordActionLogin(sameLogin) { countryRecordActionCurrent(cache, rendered) { true } })
            val request = io.tripventory.shared.api.UpdateCountryCategoryPreferencesDto(includedCategoryCodes = listOf("A"))
            val pending = async { runCatching { old.updateCountryCategoryPreferences(request) } }
            entered.await()
            kotlin.test.assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
            kotlin.test.assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), progress))
            // Same opaque login, but a new private read generation. A fresh stamp must not
            // widen the held action's original authority, even after token acquisition.
            proceed.complete(Unit)
            assertIs<CancellationException>(pending.await().exceptionOrNull())
            assertEquals(0, requests)
            assertNull(old.forBoardingPassLogin(sameLogin))
            val current = cache.privateReadRevocations.value
            provider.onAccess = { provider.token }
            val fresh = assertNotNull(root.forRecordActionLogin(sameLogin) { countryRecordActionCurrent(cache, current) { true } })
            assertEquals(0, fresh.updateCountryCategoryPreferences(request).visitedCount)
            assertEquals(1, requests)
        } finally { http.close() }
    }
}
