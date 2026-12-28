package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.AuthSessionResponseDto
import io.tripventory.shared.api.SessionAccountDto
import io.tripventory.shared.api.SessionClientPlatform
import io.tripventory.shared.api.SessionDeliveryMode
import io.tripventory.shared.auth.SessionTokenRules
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertNotSame
import kotlin.test.assertTrue

class FirstPartySessionAuthTest {
    @Test
    fun `ktor auth session client sends CSRF header, endpoints, and parses session responses`() = runBlocking {
        val requests = mutableListOf<Triple<String, String?, String>>()
        val engine = MockEngine { request ->
            requests += Triple(
                request.url.encodedPath,
                request.headers[SessionTokenRules.SESSION_CSRF_HEADER],
                request.body.toByteArray().decodeToString()
            )
            when (request.url.encodedPath) {
                "/api/v1/auth/sessions/google" -> respond(
                    content = """
                        {
                          "sessionId":"sess-1",
                          "accessToken":"tvs_at_111111111111111111111111111111111111111111",
                          "accessTokenExpiresAt":"2026-12-04T15:00:00Z",
                          "refreshToken":"tvs_rt_111111111111111111111111111111111111111111",
                          "refreshTokenExpiresAt":"2027-01-03T15:00:00Z",
                          "account":{"subject":"google-sub-1","email":"traveler@example.test","displayName":"Traveler"}
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.Created,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
                "/api/v1/auth/sessions/refresh" -> respond(
                    content = """
                        {
                          "sessionId":"sess-1",
                          "accessToken":"tvs_at_222222222222222222222222222222222222222222",
                          "accessTokenExpiresAt":"2026-12-04T15:15:00Z",
                          "refreshToken":"tvs_rt_222222222222222222222222222222222222222222",
                          "refreshTokenExpiresAt":"2027-01-03T15:15:00Z",
                          "account":{"subject":"google-sub-1","email":"traveler@example.test","displayName":"Traveler"}
                        }
                    """.trimIndent(),
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
                "/api/v1/auth/sessions/logout" -> {
                    assertEquals(HttpMethod.Post, request.method)
                    assertEquals("Bearer tvs_at_222222222222222222222222222222222222222222", request.headers[HttpHeaders.Authorization])
                    respond(content = "", status = HttpStatusCode.NoContent)
                }
                else -> error("Unexpected path: ${request.url.encodedPath}")
            }
        }
        val http = testHttpClient(engine)
        try {
            val client = KtorAuthSessionClient(http, "https://api.tripventory.test")
            val exchanged = client.exchangeGoogleIdToken("google-id-token", SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY)
            assertEquals("google-sub-1", exchanged.account.subject)
            assertEquals("tvs_rt_111111111111111111111111111111111111111111", exchanged.refreshToken)

            val refreshed = client.refresh(exchanged.refreshToken, SessionDeliveryMode.BODY)
            assertEquals("tvs_at_222222222222222222222222222222222222222222", refreshed.accessToken)
            assertEquals("tvs_rt_222222222222222222222222222222222222222222", refreshed.refreshToken)

            client.logout(refreshed.refreshToken, refreshed.accessToken, allSessions = false)

            assertEquals(3, requests.size)
            assertTrue(requests.all { it.second == SessionTokenRules.SESSION_CSRF_HEADER_VALUE })
            assertTrue(requests[0].third.contains("\"clientPlatform\":\"ANDROID\""))
        } finally {
            http.close()
        }
    }

    @Test
    fun `login generation survives token rotation but never a same-subject relogin`() = runBlocking {
        val now = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        val identity = FakeGoogleIdentitySource(
            signInResult = GoogleSignInCredential("google-id", GoogleAccount("sub-a", null, null))
        )
        val client = FakeAuthSessionClient(
            onExchange = { _, _, _ -> sessionResponse("access-first", "2026-12-04T15:15:00Z", "refresh-first") },
            onRefresh = { _, _ -> sessionResponse("access-rotated", "2026-12-04T15:30:00Z", "refresh-rotated") },
        )
        val provider = FirstPartySessionAuthProvider(identity, client, InMemoryRefreshTokenStore(),
            SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { now })
        provider.signIn()
        val first = assertNotNull(provider.loginGeneration.value)
        assertEquals("sub-a", first.subject)
        assertEquals("access-rotated", provider.refreshAccessTokenAfterUnauthorized("access-first"))
        assertSame(first, provider.loginGeneration.value)
        provider.signOut()
        assertNull(provider.loginGeneration.value)
        provider.signIn()
        val second = assertNotNull(provider.loginGeneration.value)
        assertEquals(first.subject, second.subject)
        assertNotSame(first, second)
    }

    @Test
    fun `android body mode persists rotated refresh tokens, restores without Google prompt, and preserves token when offline`() = runBlocking {
        var nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        val store = InMemoryRefreshTokenStore()
        val identity = FakeGoogleIdentitySource(
            signInResult = GoogleSignInCredential("google-id-1", GoogleAccount("sub-a", "Alice", "alice@example.test"))
        )
        val client = FakeAuthSessionClient(
            onExchange = { _, _, _ ->
                sessionResponse(
                    accessToken = "tvs_at_111111111111111111111111111111111111111111",
                    accessExpiresAt = "2026-12-04T15:15:00Z",
                    refreshToken = "tvs_rt_111111111111111111111111111111111111111111"
                )
            },
            onRefresh = { token, _ ->
                assertEquals("tvs_rt_111111111111111111111111111111111111111111", token)
                sessionResponse(
                    accessToken = "tvs_at_222222222222222222222222222222222222222222",
                    accessExpiresAt = "2026-12-04T15:30:00Z",
                    refreshToken = "tvs_rt_222222222222222222222222222222222222222222"
                )
            }
        )

        val firstLaunch = FirstPartySessionAuthProvider(
            identity, client, store, SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { nowMillis }
        )
        val signedIn = firstLaunch.signIn("en")
        assertEquals("sub-a", signedIn.subject)
        assertEquals("tvs_rt_111111111111111111111111111111111111111111", store.read())

        // Simulate app restart with fresh in-memory state: restores from persisted refresh token.
        val secondLaunch = FirstPartySessionAuthProvider(
            identity, client, store, SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { nowMillis }
        )
        val restored = secondLaunch.restoreSession()
        assertEquals("sub-a", restored?.subject)
        assertEquals(0, identity.restoreCalls)
        assertEquals("tvs_at_222222222222222222222222222222222222222222", secondLaunch.accessTokenOrNull())
        assertEquals("tvs_rt_222222222222222222222222222222222222222222", store.read())

        // Offline restart preserves the persisted refresh token instead of wiping it.
        val offlineClient = FakeAuthSessionClient(
            onRefresh = { _, _ -> throw IllegalStateException("Network unreachable") }
        )
        val offlineLaunch = FirstPartySessionAuthProvider(
            identity, offlineClient, store, SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { nowMillis }
        )
        assertNull(offlineLaunch.restoreSession())
        assertEquals("tvs_rt_222222222222222222222222222222222222222222", store.read())
    }

    @Test
    fun `web cookie mode restores session silently without storing refresh token locally and notifies on expiry`() = runBlocking {
        var nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        var refreshCalls = 0
        val client = FakeAuthSessionClient(
            onRefresh = { token, mode ->
                assertNull(token)
                assertEquals(SessionDeliveryMode.COOKIE, mode)
                refreshCalls++
                if (refreshCalls == 1) {
                    sessionResponse(
                        accessToken = "tvs_at_cookie_11111111111111111111111111111111111",
                        accessExpiresAt = "2026-12-04T15:10:00Z",
                        refreshToken = null
                    )
                } else {
                    throw ApiCallException(401, "Session has been revoked")
                }
            }
        )
        val provider = FirstPartySessionAuthProvider(
            FakeGoogleIdentitySource(),
            client,
            NoOpRefreshTokenStore,
            SessionClientPlatform.WEB,
            SessionDeliveryMode.COOKIE,
            { nowMillis }
        )
        var expiredNotified = false
        provider.setOnSessionExpired { withContext(Dispatchers.Default) { delay(10); expiredNotified = true } }

        val restored = provider.restoreSession()
        assertEquals("sub-a", restored?.subject)
        assertEquals("tvs_at_cookie_11111111111111111111111111111111111", provider.accessTokenOrNull())

        // Advance inside expiry skew window -> triggers silent refresh -> server returns 401 -> session cleared.
        nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:09:30Z")!!
        assertNull(provider.accessTokenOrNull())
        assertTrue(expiredNotified)
        assertNull(provider.currentAccountOrNull())
    }

    @Test
    fun `concurrent access token requests near expiry perform exactly one refresh rotation`() = runBlocking {
        var nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        val store = InMemoryRefreshTokenStore("tvs_rt_initial_1111111111111111111111111111111111")
        var refreshCount = 0
        val client = FakeAuthSessionClient(
            onRefresh = { _, _ ->
                refreshCount++
                delay(40)
                sessionResponse(
                    accessToken = "tvs_at_rotated_1111111111111111111111111111111111",
                    accessExpiresAt = "2026-12-04T15:20:00Z",
                    refreshToken = "tvs_rt_rotated_1111111111111111111111111111111111"
                )
            }
        )
        val provider = FirstPartySessionAuthProvider(
            FakeGoogleIdentitySource(),
            client,
            store,
            SessionClientPlatform.ANDROID,
            SessionDeliveryMode.BODY,
            { nowMillis }
        )

        val tokens = (1..5).map { async { provider.accessTokenOrNull() } }.awaitAll()
        assertEquals(1, refreshCount)
        assertTrue(tokens.all { it == "tvs_at_rotated_1111111111111111111111111111111111" })
        assertEquals("tvs_rt_rotated_1111111111111111111111111111111111", store.read())
    }

    @Test
    fun `revoked stored refresh token falls back to Google credential restore and exchanges a fresh session`() = runBlocking {
        val nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        val store = InMemoryRefreshTokenStore("tvs_rt_stale_111111111111111111111111111111111111")
        val identity = FakeGoogleIdentitySource(
            restoreResult = GoogleSignInCredential("google-restored-jwt", GoogleAccount("sub-a", "Alice", "alice@example.test"))
        )
        val client = FakeAuthSessionClient(
            onRefresh = { _, _ -> throw ApiCallException(401, "Expired refresh token") },
            onExchange = { idToken, _, _ ->
                assertEquals("google-restored-jwt", idToken)
                sessionResponse(
                    accessToken = "tvs_at_fresh_111111111111111111111111111111111111",
                    accessExpiresAt = "2026-12-04T15:15:00Z",
                    refreshToken = "tvs_rt_fresh_111111111111111111111111111111111111"
                )
            }
        )
        val provider = FirstPartySessionAuthProvider(
            identity, client, store, SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { nowMillis }
        )

        val restored = provider.restoreSession()
        assertEquals("sub-a", restored?.subject)
        assertEquals(1, identity.restoreCalls)
        assertEquals("tvs_rt_fresh_111111111111111111111111111111111111", store.read())
    }

    @Test
    fun `ktor flight client retries once after 401 using refreshed first-party access token`() = runBlocking {
        val authHeaders = mutableListOf<String?>()
        val engine = MockEngine { request ->
            val auth = request.headers[HttpHeaders.Authorization]
            authHeaders += auth
            if (auth == "Bearer tvs_at_old") {
                respond(
                    content = """{"status":401,"detail":"Session access token is invalid or expired"}""",
                    status = HttpStatusCode.Unauthorized,
                    headers = headersOf(HttpHeaders.ContentType, "application/problem+json")
                )
            } else {
                respond(
                    content = "[]",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        }
        val tokenProvider = object : AccessTokenProvider {
            override suspend fun accessTokenOrNull(): String = "tvs_at_old"
            override suspend fun refreshAccessTokenAfterUnauthorized(failedToken: String?): String {
                assertEquals("tvs_at_old", failedToken)
                return "tvs_at_refreshed"
            }
        }
        val http = testHttpClient(engine)
        try {
            val flights = KtorFlightApi(http, "https://api.tripventory.test", tokenProvider).myFlights()
            assertTrue(flights.isEmpty())
            assertEquals(listOf<String?>("Bearer tvs_at_old", "Bearer tvs_at_refreshed"), authHeaders)
        } finally {
            http.close()
        }
    }

    @Test
    fun `sign out revokes server session, clears local refresh store, and signs out identity delegate`() = runBlocking {
        val nowMillis = SessionTokenRules.parseIsoUtcEpochMillis("2026-12-04T15:00:00Z")!!
        val store = InMemoryRefreshTokenStore()
        val identity = FakeGoogleIdentitySource(
            signInResult = GoogleSignInCredential("google-id-1", GoogleAccount("sub-a", "Alice", "alice@example.test"))
        )
        var loggedOutRefresh: String? = null
        var loggedOutAccess: String? = null
        val client = FakeAuthSessionClient(
            onExchange = { _, _, _ ->
                sessionResponse(
                    accessToken = "tvs_at_111111111111111111111111111111111111111111",
                    accessExpiresAt = "2026-12-04T15:15:00Z",
                    refreshToken = "tvs_rt_111111111111111111111111111111111111111111"
                )
            },
            onLogout = { refresh, access, _ ->
                loggedOutRefresh = refresh
                loggedOutAccess = access
            }
        )
        val provider = FirstPartySessionAuthProvider(
            identity, client, store, SessionClientPlatform.ANDROID, SessionDeliveryMode.BODY, { nowMillis }
        )
        provider.signIn("en")
        provider.signOut()

        assertEquals("tvs_rt_111111111111111111111111111111111111111111", loggedOutRefresh)
        assertEquals("tvs_at_111111111111111111111111111111111111111111", loggedOutAccess)
        assertNull(store.read())
        assertNull(provider.currentAccountOrNull())
        assertEquals(1, identity.signOutCalls)
    }

    @Test
    fun `ktor auth session client maps RFC 9457 error detail to ApiCallException`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"status":401,"detail":"Refresh token reuse detected; the session has been revoked"}""",
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, "application/problem+json")
            )
        }
        val http = testHttpClient(engine)
        try {
            val error = assertFailsWith<ApiCallException> {
                KtorAuthSessionClient(http, "https://api.tripventory.test")
                    .refresh("tvs_rt_replayed_111111111111111111111111111111111", SessionDeliveryMode.BODY)
            }
            assertEquals(401, error.statusCode)
            assertEquals("Refresh token reuse detected; the session has been revoked", error.message)
        } finally {
            http.close()
        }
    }

    private fun sessionResponse(
        accessToken: String,
        accessExpiresAt: String,
        refreshToken: String?
    ) = AuthSessionResponseDto(
        sessionId = "sess-1",
        accessToken = accessToken,
        accessTokenExpiresAt = accessExpiresAt,
        refreshToken = refreshToken,
        refreshTokenExpiresAt = "2027-01-03T15:00:00Z",
        account = SessionAccountDto(subject = "sub-a", email = "alice@example.test", displayName = "Alice")
    )

    private fun testHttpClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false })
        }
    }

    private class FakeGoogleIdentitySource(
        private val restoreResult: GoogleSignInCredential? = null,
        private val signInResult: GoogleSignInCredential? = null
    ) : GoogleIdentitySource {
        var restoreCalls = 0
        var signOutCalls = 0

        override suspend fun restoreCredential(): GoogleSignInCredential? {
            restoreCalls++
            return restoreResult
        }

        override suspend fun signIn(languageTag: String): GoogleSignInCredential =
            signInResult ?: error("Unexpected signIn")

        override suspend fun signOut() {
            signOutCalls++
        }
    }

    private class FakeAuthSessionClient(
        private val onExchange: suspend (String, SessionClientPlatform, SessionDeliveryMode) -> AuthSessionResponseDto = { _, _, _ -> error("Unexpected exchange") },
        private val onRefresh: suspend (String?, SessionDeliveryMode) -> AuthSessionResponseDto = { _, _ -> error("Unexpected refresh") },
        private val onLogout: suspend (String?, String?, Boolean) -> Unit = { _, _, _ -> }
    ) : AuthSessionClient {
        override suspend fun exchangeGoogleIdToken(
            idToken: String,
            clientPlatform: SessionClientPlatform,
            deliveryMode: SessionDeliveryMode
        ): AuthSessionResponseDto = onExchange(idToken, clientPlatform, deliveryMode)

        override suspend fun refresh(
            refreshToken: String?,
            deliveryMode: SessionDeliveryMode
        ): AuthSessionResponseDto = onRefresh(refreshToken, deliveryMode)

        override suspend fun logout(refreshToken: String?, accessToken: String?, allSessions: Boolean) =
            onLogout(refreshToken, accessToken, allSessions)
    }
}
