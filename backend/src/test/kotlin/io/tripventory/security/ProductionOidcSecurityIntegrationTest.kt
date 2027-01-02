package io.tripventory.security

import io.tripventory.backend.TripventoryApplication
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.oauth2.jwt.BadJwtException
import org.springframework.security.oauth2.jwt.Jwt
import org.springframework.security.oauth2.jwt.JwtDecoder
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import io.tripventory.testing.SharedPostgisContainer
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(
    classes = [TripventoryApplication::class],
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    // These OIDC assertions share one loopback address and a Spring context; test rate limits separately.
    properties = ["tripventory.abuse-limits.auth-sessions.capacity=1000"],
)
@ActiveProfiles("test")
@Import(ProductionOidcSecurityIntegrationTest.FakeIssuerConfiguration::class)
class ProductionOidcSecurityIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var objectMapper: ObjectMapper

    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()

    @BeforeEach
    fun cleanSessions() {
        jdbc.update("DELETE FROM auth_access_token")
        jdbc.update("DELETE FROM auth_refresh_token")
        jdbc.update("DELETE FROM auth_session")
    }

    @Test
    fun `mobile administration rejects travellers and reconciles reviewed commissions`() {
        val root = "/api/v1/admin/reference"
        val admin = "catalogue-test-token"
        assertEquals(401, get("$root/mobile").statusCode())
        assertEquals(403, get("$root/mobile", "user-a-token").statusCode())
        assertEquals(403, post("$root/mobile-offers/update", """{"action":"stop"}""", "user-b-token").statusCode())
        val panel = get("$root/mobile", admin)
        assertEquals(200, panel.statusCode())
        assertTrue(panel.body().contains("Affiliate Revenue"))
        assertTrue(panel.headers().firstValue("cache-control").orElse("").contains("no-store"))
        val csv = "partner,transaction,item,revision,stage,minor,currency\n" +
            "AIRALO,SYNTH,TEST,1,APPROVED,800,PLN\nAIRALO,SYNTH,TEST,2,PAID,800,PLN\nAIRALO,SYNTH,TEST,3,REVERSED,300,PLN"
        val payload = objectMapper.writeValueAsString(mapOf("csvText" to csv))
        val path = "$root/affiliate-revenue"
        assertEquals(403, post("$path/import", payload, "user-a-token").statusCode())
        assertEquals(200, post("$path/preview", payload, admin).statusCode())
        assertEquals("[]", get(path, admin).body())
        repeat(2) { assertEquals(200, post("$path/import", payload, admin).statusCode()) }
        val correction = objectMapper.writeValueAsString(mapOf(
            "csvText" to "partner,transaction,item,revision,stage,amount,currency\nAIRALO,SYNTH,TEST,4,REVERSED,100,PLN",
            "columns" to mapOf("minor" to "amount")))
        val preview = post("$path/preview", correction, admin)
        assertEquals(200, preview.statusCode())
        assertTrue(preview.body().contains("\"netMinor\":400"))
        assertEquals(403, get("$root/mobile-offers", "user-a-token").statusCode())
        val status = get("$root/mobile-offers", admin)
        assertEquals(200, status.statusCode())
        assertTrue(status.body().contains("dailyLimit"))
        assertEquals(2, jdbc.queryForObject("SELECT count(*) FROM connect_audit_log WHERE provider_id='mobile' AND event_type='statement_import'", Int::class.java))
        val summary = get(path, admin)
        assertEquals(200, summary.statusCode())
        assertFalse(summary.body().contains("SYNTH"))
        assertTrue(summary.body().contains("\"netMinor\":500"))
        assertTrue(summary.body().contains("\"outstandingMinor\":-300"))
    }

    @Test
    fun `private memories bind every operation to the signed in account`() {
        val root = "/api/v1/account/memories"
        val path = "$root/${UUID.randomUUID()}"
        val a = "user-a-token"
        val b = "user-b-token"
        fun save(token: String, version: Long, text: String): HttpResponse<String> {
            val body = """{"expectedVersion":$version,"content":{"text":"$text"}}"""
            return http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer $token")
                    .PUT(HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString()
            )
        }

        assertEquals(401, get(root).statusCode())
        assertEquals(401, delete("$path?expectedVersion=1").statusCode())
        assertEquals(401, save("wrong-issuer-token", 0, "SYNTH-invalid").statusCode())
        assertEquals(200, save(a, 0, "SYNTH-A-only").statusCode())
        assertEquals(404, get(path, b).statusCode())
        assertEquals(404, save(b, 1, "SYNTH-overwrite").statusCode())
        assertEquals(404, delete("$path?expectedVersion=1", b).statusCode())
        val other = get("$root?userId=${parseJson(get(root, a).body()).path("userId").asString()}", b)
        assertEquals(200, other.statusCode())
        assertFalse(other.body().contains("SYNTH-A-only"))
        // Identical client IDs in separate accounts must neither collide nor reveal existence.
        assertEquals(200, save(b, 0, "SYNTH-B-only").statusCode())
        assertTrue(get(path, a).body().contains("SYNTH-A-only"))
        assertTrue(get(path, b).body().contains("SYNTH-B-only"))
        assertEquals(204, delete("$path?expectedVersion=1", a).statusCode())
        assertEquals(200, get(path, b).statusCode())
        assertEquals(204, delete("$path?expectedVersion=1", b).statusCode())
    }

    @Test
    fun `production API rejects anonymous requests and accepts only configured issuer tokens`() {
        val anonymous = get("/api/v1/flights")
        assertEquals(401, anonymous.statusCode())
        assertEquals(401, get("/api/v1/flights/statistics?timeZone=Europe/Warsaw").statusCode())
        assertEquals(401, get("/api/v1/airports/directory?query=Krakow").statusCode())
        assertEquals(401, get("/api/v1/airports/KRK").statusCode())
        assertEquals(401, get("/api/v1/sights/top-1000/progress").statusCode())
        assertEquals(401, get("/api/v1/sights/top-1000").statusCode())
        assertEquals(401, get("/api/v1/sharing/circles").statusCode())
        assertEquals(401, delete("/api/v1/live/moments/${UUID.randomUUID()}").statusCode())
        assertEquals(401, delete("/api/v1/live/moments/${UUID.randomUUID()}", "wrong-issuer-token").statusCode())
        val hereNowBody = """{"placeId":"${UUID.randomUUID()}","observedAt":"2026-12-24T12:00:00Z","deviceZone":"UTC","clientMutationId":"${UUID.randomUUID()}"}"""
        val flightLiveBody = """{"state":"LANDED","observedAt":"2026-12-24T12:00:00Z","clientMutationId":"${UUID.randomUUID()}"}"""
        assertEquals(401, post("/api/v1/live/here-now", hereNowBody).statusCode())
        assertEquals(401, post("/api/v1/live/here-now", hereNowBody, bearerToken = "wrong-issuer-token").statusCode())
        assertEquals(401, post("/api/v1/flights/${UUID.randomUUID()}/live-state", flightLiveBody).statusCode())
        assertEquals(401, post("/api/v1/flights/${UUID.randomUUID()}/live-state", flightLiveBody, bearerToken = "wrong-issuer-token").statusCode())

        val wrongIssuer = get("/api/v1/flights", "wrong-issuer-token")
        assertEquals(401, wrongIssuer.statusCode())

        val wrongAudience = get("/api/v1/flights", "wrong-audience-token")
        assertEquals(401, wrongAudience.statusCode())

        val first = get("/api/v1/flights", "user-a-token")
        val firstStats = get("/api/v1/flights/statistics?timeZone=Europe/Warsaw", "user-a-token")
        val directoryAuth = get("/api/v1/airports/directory?query=Krakow", "user-a-token")
        val sightsProgress = get("/api/v1/sights/top-1000/progress", "user-a-token")
        val sightsFull = get("/api/v1/sights/top-1000", "user-a-token")
        val sameGoogleAccountRepeatLogin = get("/api/v1/flights", "user-a-alternate-issuer-token")
        val second = get("/api/v1/flights", "user-b-token")
        assertEquals(200, first.statusCode(), first.body())
        assertEquals(200, firstStats.statusCode(), firstStats.body())
        assertEquals(200, directoryAuth.statusCode(), directoryAuth.body())
        assertEquals(200, sightsProgress.statusCode(), sightsProgress.body())
        assertEquals(200, sightsFull.statusCode(), sightsFull.body())
        assertTrue(firstStats.body().contains("\"timeZoneId\":\"Europe/Warsaw\""))
        assertEquals(200, sameGoogleAccountRepeatLogin.statusCode(), sameGoogleAccountRepeatLogin.body())
        assertEquals(200, second.statusCode(), second.body())
        assertEquals("[]", first.body())
        assertEquals("[]", second.body())
        assertEquals(404, delete("/api/v1/live/moments/${UUID.randomUUID()}", "user-a-token").statusCode())
        assertEquals(404, post("/api/v1/live/here-now", hereNowBody, bearerToken = "user-a-token").statusCode())
        assertEquals(404, post("/api/v1/flights/${UUID.randomUUID()}/live-state", flightLiveBody, bearerToken = "user-a-token").statusCode())

        val preflightAllowed = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/statistics"))
                .header("Origin", "https://app.tripventory.example")
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization,accept-language")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertEquals(200, preflightAllowed.statusCode())
        assertEquals("https://app.tripventory.example", preflightAllowed.headers().firstValue("Access-Control-Allow-Origin").orElse(null))

        val preflightRejected = http.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/statistics"))
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "GET")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertNull(preflightRejected.headers().firstValue("Access-Control-Allow-Origin").orElse(null))

        val ids = jdbc.query(
            "SELECT user_id FROM oidc_identity WHERE issuer = ? AND subject IN ('subject-a', 'subject-b') ORDER BY subject",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, ISSUER
        )
        assertEquals(2, ids.distinct().size)
        assertNotEquals(ids[0], ids[1])
        val alternateIssuerId = jdbc.queryForObject(
            "SELECT user_id FROM oidc_identity WHERE issuer = ? AND subject = 'subject-a'",
            UUID::class.java, "https://accounts.google.com"
        )
        assertEquals(ids.first(), alternateIssuerId)
        assertTrue(jdbc.queryForObject("SELECT count(*) FROM oidc_identity WHERE issuer = ?", Int::class.java, ISSUER)!! >= 2)
    }

    @Test
    fun `android body mode exchanges verified Google token, shares canonical identity, hashes DB tokens, and rotates`() {
        val wrongIssuer = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"wrong-issuer-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
        )
        assertEquals(401, wrongIssuer.statusCode())

        val wrongAudience = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"wrong-audience-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
        )
        assertEquals(401, wrongAudience.statusCode())

        val exchanged = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
        )
        assertEquals(201, exchanged.statusCode())
        assertEquals("no-store", exchanged.headers().firstValue("Cache-Control").orElse(null))
        assertTrue(exchanged.headers().allValues("Set-Cookie").isEmpty())

        val sessionJson = parseJson(exchanged.body())
        val accessToken1 = sessionJson.path("accessToken").asString()
        val refreshToken1 = sessionJson.path("refreshToken").asString()
        val sessionId = UUID.fromString(sessionJson.path("sessionId").asString())
        assertTrue(accessToken1.startsWith("tvs_at_"))
        assertTrue(refreshToken1.startsWith("tvs_rt_"))
        assertEquals("subject-a", sessionJson.path("account").path("subject").asString())
        assertEquals("alice@example.test", sessionJson.path("account").path("email").asString())

        // Plaintext tokens are never persisted in PostgreSQL.
        val storedRefreshHashes = jdbc.query(
            "SELECT token_hash FROM auth_refresh_token WHERE session_id = ?",
            { rs, _ -> rs.getString(1) }, sessionId
        )
        val storedAccessHashes = jdbc.query(
            "SELECT token_hash FROM auth_access_token WHERE session_id = ?",
            { rs, _ -> rs.getString(1) }, sessionId
        )
        assertEquals(1, storedRefreshHashes.size)
        assertEquals(1, storedAccessHashes.size)
        assertNotEquals(refreshToken1, storedRefreshHashes.single())
        assertNotEquals(accessToken1, storedAccessHashes.single())
        assertEquals(64, storedRefreshHashes.single().length)
        assertEquals(64, storedAccessHashes.single().length)

        // First-party access token resolves to the exact same internal account as Google JWTs.
        val collectionName = "Session Identity ${UUID.randomUUID()}"
        val createdCollection = post(
            "/api/v1/collections",
            """{"name":"$collectionName","description":"Created via first-party session"}""",
            bearerToken = accessToken1
        )
        assertEquals(201, createdCollection.statusCode())

        val listedWithGoogleAlternateIssuer = get("/api/v1/collections", "user-a-alternate-issuer-token")
        assertEquals(200, listedWithGoogleAlternateIssuer.statusCode())
        assertTrue(listedWithGoogleAlternateIssuer.body().contains(collectionName))

        val listedByUserB = get("/api/v1/collections", "user-b-token")
        assertEquals(200, listedByUserB.statusCode())
        assertFalse(listedByUserB.body().contains(collectionName))

        // First-party user sessions never receive catalogue-admin scopes.
        val adminAttempt = post(
            "/api/v1/admin/reference/relationships",
            """{"parentGeoEntityId":"${UUID.randomUUID()}","childGeoEntityId":"${UUID.randomUUID()}","relationshipType":"CONTAINS","sourceCode":"TEST"}""",
            bearerToken = accessToken1
        )
        assertEquals(403, adminAttempt.statusCode(), adminAttempt.body())

        // Rotate refresh token -> receives a fresh pair that authenticates API calls.
        val refreshed = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"$refreshToken1","deliveryMode":"BODY"}"""
        )
        assertEquals(200, refreshed.statusCode())
        assertEquals("no-store", refreshed.headers().firstValue("Cache-Control").orElse(null))
        val refreshedJson = parseJson(refreshed.body())
        val accessToken2 = refreshedJson.path("accessToken").asString()
        val refreshToken2 = refreshedJson.path("refreshToken").asString()
        assertNotEquals(accessToken1, accessToken2)
        assertNotEquals(refreshToken1, refreshToken2)
        assertEquals(200, get("/api/v1/flights", accessToken2).statusCode())
    }

    @Test
    fun `web cookie mode issues HttpOnly refresh cookie, enforces CSRF header, rotates, and clears on logout`() {
        val exchangeMissingCsrf = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"user-a-token","clientPlatform":"WEB","deliveryMode":"COOKIE"}"""
        )
        assertEquals(401, exchangeMissingCsrf.statusCode())
        assertTrue(exchangeMissingCsrf.headers().allValues("Set-Cookie").isEmpty())

        val exchanged = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"user-a-token","clientPlatform":"WEB","deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("X-Tripventory-Session" to "1")
        )
        assertEquals(201, exchanged.statusCode())
        val exchangedJson = parseJson(exchanged.body())
        assertTrue(exchangedJson.path("refreshToken").isMissingNode || exchangedJson.path("refreshToken").isNull)
        val accessToken1 = exchangedJson.path("accessToken").asString()

        val setCookie1 = exchanged.headers().firstValue("Set-Cookie").orElse("")
        assertTrue(setCookie1.contains("HttpOnly"), "Expected HttpOnly cookie: $setCookie1")
        assertTrue(setCookie1.contains("Path=/api/v1/auth/sessions"), "Expected path-scoped cookie: $setCookie1")
        assertTrue(setCookie1.contains("SameSite=Lax"), "Expected SameSite=Lax: $setCookie1")
        val cookiePair1 = setCookie1.substringBefore(';')

        // Cookie refresh without CSRF header is rejected.
        val missingCsrf = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("Cookie" to cookiePair1)
        )
        assertEquals(401, missingCsrf.statusCode())

        // Cookie refresh with CSRF header rotates the cookie and omits refreshToken from JSON.
        val refreshed = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("Cookie" to cookiePair1, "X-Tripventory-Session" to "1")
        )
        assertEquals(200, refreshed.statusCode())
        val refreshedJson = parseJson(refreshed.body())
        assertTrue(refreshedJson.path("refreshToken").isMissingNode || refreshedJson.path("refreshToken").isNull)
        val accessToken2 = refreshedJson.path("accessToken").asString()
        val setCookie2 = refreshed.headers().firstValue("Set-Cookie").orElse("")
        val cookiePair2 = setCookie2.substringBefore(';')
        assertNotEquals(cookiePair1, cookiePair2)
        assertEquals(200, get("/api/v1/flights", accessToken2).statusCode())

        // Logout revokes the session, clears the cookie, and invalidates access & refresh tokens immediately.
        val logout = post(
            "/api/v1/auth/sessions/logout",
            """{"allSessions":false}""",
            bearerToken = accessToken2,
            extraHeaders = mapOf("Cookie" to cookiePair2, "X-Tripventory-Session" to "1")
        )
        assertEquals(204, logout.statusCode())
        val clearedCookie = logout.headers().firstValue("Set-Cookie").orElse("")
        assertTrue(clearedCookie.contains("Max-Age=0"), "Expected Max-Age=0 cookie clearing: $clearedCookie")
        assertEquals(401, get("/api/v1/flights", accessToken1).statusCode())
        assertEquals(401, get("/api/v1/flights", accessToken2).statusCode())

        val refreshAfterLogout = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("Cookie" to cookiePair2, "X-Tripventory-Session" to "1")
        )
        assertEquals(401, refreshAfterLogout.statusCode())
    }

    @Test
    fun `body mode refresh rejects missing or blank body token without falling back to or consuming refresh cookie`() {
        val exchanged = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"user-a-token","clientPlatform":"WEB","deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("X-Tripventory-Session" to "1")
        )
        assertEquals(201, exchanged.statusCode())
        val cookiePair = exchanged.headers().firstValue("Set-Cookie").orElse("").substringBefore(';')

        // BODY mode + missing body token + refresh cookie + missing CSRF header -> 401, cookie untouched.
        val missingBodyNoCsrf = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"BODY"}""",
            extraHeaders = mapOf("Cookie" to cookiePair)
        )
        assertEquals(401, missingBodyNoCsrf.statusCode())
        assertTrue(missingBodyNoCsrf.headers().allValues("Set-Cookie").isEmpty())

        // BODY mode + blank body token + refresh cookie + missing CSRF header -> 401, cookie untouched.
        val blankBodyNoCsrf = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"   ","deliveryMode":"BODY"}""",
            extraHeaders = mapOf("Cookie" to cookiePair)
        )
        assertEquals(401, blankBodyNoCsrf.statusCode())
        assertTrue(blankBodyNoCsrf.headers().allValues("Set-Cookie").isEmpty())

        // Even with a CSRF header, BODY mode must not consume or exfiltrate the HttpOnly cookie into JSON.
        val missingBodyWithCsrf = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"BODY"}""",
            extraHeaders = mapOf("Cookie" to cookiePair, "X-Tripventory-Session" to "1")
        )
        assertEquals(401, missingBodyWithCsrf.statusCode())
        assertTrue(missingBodyWithCsrf.headers().allValues("Set-Cookie").isEmpty())

        // The original cookie token was never consumed and still refreshes legitimately in COOKIE mode.
        val validCookieRefresh = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("Cookie" to cookiePair, "X-Tripventory-Session" to "1")
        )
        assertEquals(200, validCookieRefresh.statusCode())

        // Conversely, COOKIE mode must not fall back to a body refresh token when no cookie is sent.
        val bodySession = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val bodyRefreshToken = bodySession.path("refreshToken").asString()
        val cookieModeWithBodyOnly = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"$bodyRefreshToken","deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("X-Tripventory-Session" to "1")
        )
        assertEquals(401, cookieModeWithBodyOnly.statusCode())

        // The body refresh token remains unconsumed and works in BODY mode.
        val validBodyRefresh = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"$bodyRefreshToken","deliveryMode":"BODY"}"""
        )
        assertEquals(200, validBodyRefresh.statusCode())
    }

    @Test
    fun `logout enforces CSRF for cookie sessions and does not fall back to or clear cookies from body-token requests`() {
        val exchanged = post(
            "/api/v1/auth/sessions/google",
            """{"idToken":"user-a-token","clientPlatform":"WEB","deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("X-Tripventory-Session" to "1")
        )
        assertEquals(201, exchanged.statusCode())
        val accessToken = parseJson(exchanged.body()).path("accessToken").asString()
        val cookiePair = exchanged.headers().firstValue("Set-Cookie").orElse("").substringBefore(';')

        // Cookie logout without CSRF header is rejected without clearing or revoking the session.
        val missingCsrfLogout = post(
            "/api/v1/auth/sessions/logout",
            """{"allSessions":false}""",
            extraHeaders = mapOf("Cookie" to cookiePair)
        )
        assertEquals(401, missingCsrfLogout.statusCode())
        assertTrue(missingCsrfLogout.headers().allValues("Set-Cookie").isEmpty())

        // Explicit blank body refreshToken without CSRF header is rejected without falling back to cookie.
        val blankBodyLogout = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"   ","allSessions":false}""",
            extraHeaders = mapOf("Cookie" to cookiePair)
        )
        assertEquals(401, blankBodyLogout.statusCode())
        assertTrue(blankBodyLogout.headers().allValues("Set-Cookie").isEmpty())

        // A bogus body refreshToken without CSRF header must not consume or clear the refresh cookie.
        val bogusBodyLogout = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"tvs_rt_unrelated_token","allSessions":false}""",
            extraHeaders = mapOf("Cookie" to cookiePair)
        )
        assertEquals(204, bogusBodyLogout.statusCode())
        assertTrue(bogusBodyLogout.headers().allValues("Set-Cookie").isEmpty())

        // The cookie session and its access token are still completely intact.
        assertEquals(200, get("/api/v1/flights", accessToken).statusCode())
        val validCookieRefresh = post(
            "/api/v1/auth/sessions/refresh",
            """{"deliveryMode":"COOKIE"}""",
            extraHeaders = mapOf("Cookie" to cookiePair, "X-Tripventory-Session" to "1")
        )
        assertEquals(200, validCookieRefresh.statusCode())
    }

    @Test
    fun `cross-account logout rejects foreign refresh token without revoking victim session while owner logout works`() {
        val userASession = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val userBSession = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-b-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val userAAccess = userASession.path("accessToken").asString()
        val userARefresh = userASession.path("refreshToken").asString()
        val userBAccess = userBSession.path("accessToken").asString()
        val userBRefresh = userBSession.path("refreshToken").asString()

        // User A (authenticated via first-party access token) cannot revoke User B's session.
        val crossAccountLogout = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"$userBRefresh","allSessions":false}""",
            bearerToken = userAAccess
        )
        assertEquals(401, crossAccountLogout.statusCode())

        // User A (authenticated via Google ID token, allSessions=true) also cannot revoke User B's sessions.
        val crossAccountLogoutAll = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"$userBRefresh","allSessions":true}""",
            bearerToken = "user-a-token"
        )
        assertEquals(401, crossAccountLogoutAll.statusCode())

        // User B's access and refresh tokens remain completely valid.
        assertEquals(200, get("/api/v1/flights", userBAccess).statusCode())
        val userBRefreshed = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"$userBRefresh","deliveryMode":"BODY"}"""
        )
        assertEquals(200, userBRefreshed.statusCode())

        // User A's own legitimate logout still succeeds and revokes User A's session only.
        val ownerLogout = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"$userARefresh","allSessions":false}""",
            bearerToken = userAAccess
        )
        assertEquals(204, ownerLogout.statusCode())
        assertEquals(401, get("/api/v1/flights", userAAccess).statusCode())
        assertEquals(
            401,
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$userARefresh","deliveryMode":"BODY"}""").statusCode()
        )
        assertEquals(200, get("/api/v1/flights", parseJson(userBRefreshed.body()).path("accessToken").asString()).statusCode())
    }

    @Test
    fun `refresh token reuse revokes the entire session family durably and blocks active access tokens`() {
        val exchanged = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val sessionId = UUID.fromString(exchanged.path("sessionId").asString())
        val access1 = exchanged.path("accessToken").asString()
        val refresh1 = exchanged.path("refreshToken").asString()

        val rotated = parseJson(
            post(
                "/api/v1/auth/sessions/refresh",
                """{"refreshToken":"$refresh1","deliveryMode":"BODY"}"""
            ).body()
        )
        val access2 = rotated.path("accessToken").asString()
        val refresh2 = rotated.path("refreshToken").asString()

        // Replay the previously rotated refresh token -> triggers family revocation.
        val replay = post(
            "/api/v1/auth/sessions/refresh",
            """{"refreshToken":"$refresh1","deliveryMode":"BODY"}"""
        )
        assertEquals(401, replay.statusCode())

        val revocationReason = jdbc.queryForObject(
            "SELECT revocation_reason FROM auth_session WHERE id = ?",
            String::class.java, sessionId
        )
        assertEquals("REFRESH_TOKEN_REUSE", revocationReason)

        // Both the newest refresh token and every access token in that session family are now revoked.
        assertEquals(
            401,
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$refresh2","deliveryMode":"BODY"}""").statusCode()
        )
        assertEquals(401, get("/api/v1/flights", access1).statusCode())
        assertEquals(401, get("/api/v1/flights", access2).statusCode())
    }

    @Test
    fun `concurrent refresh race with the same refresh token succeeds at most once`() {
        val exchanged = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val refresh1 = exchanged.path("refreshToken").asString()

        val first = CompletableFuture.supplyAsync {
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$refresh1","deliveryMode":"BODY"}""")
        }
        val second = CompletableFuture.supplyAsync {
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$refresh1","deliveryMode":"BODY"}""")
        }
        val statuses = listOf(first.get(10, TimeUnit.SECONDS).statusCode(), second.get(10, TimeUnit.SECONDS).statusCode()).sorted()
        assertEquals(listOf(200, 401), statuses)
    }

    @Test
    fun `logout all sessions revokes all devices for the account without affecting other users`() {
        val userASession1 = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val userASession2 = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"WEB","deliveryMode":"BODY"}"""
            ).body()
        )
        val userBSession = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-b-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )

        val logoutAll = post(
            "/api/v1/auth/sessions/logout",
            """{"allSessions":true}""",
            bearerToken = userASession1.path("accessToken").asString()
        )
        assertEquals(204, logoutAll.statusCode())

        assertEquals(401, get("/api/v1/flights", userASession1.path("accessToken").asString()).statusCode())
        assertEquals(401, get("/api/v1/flights", userASession2.path("accessToken").asString()).statusCode())
        assertEquals(200, get("/api/v1/flights", userBSession.path("accessToken").asString()).statusCode())
    }

    @Test
    fun `expired access and refresh tokens are rejected and logout tolerates an expired access token`() {
        val exchanged = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val sessionId = UUID.fromString(exchanged.path("sessionId").asString())
        val accessToken = exchanged.path("accessToken").asString()
        val refreshToken = exchanged.path("refreshToken").asString()

        val past = Timestamp.from(Instant.now().minusSeconds(60))
        jdbc.update("UPDATE auth_access_token SET created_at = ?, expires_at = ? WHERE session_id = ?", Timestamp.from(Instant.now().minusSeconds(120)), past, sessionId)
        assertEquals(401, get("/api/v1/flights", accessToken).statusCode())

        // Logout with an expired access token still succeeds and revokes the refresh token.
        val logoutWithExpiredAccess = post(
            "/api/v1/auth/sessions/logout",
            """{"refreshToken":"$refreshToken","allSessions":false}""",
            bearerToken = accessToken
        )
        assertEquals(204, logoutWithExpiredAccess.statusCode())
        assertEquals(
            401,
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$refreshToken","deliveryMode":"BODY"}""").statusCode()
        )

        // Separately verify natural refresh-token expiration.
        val second = parseJson(
            post(
                "/api/v1/auth/sessions/google",
                """{"idToken":"user-a-token","clientPlatform":"ANDROID","deliveryMode":"BODY"}"""
            ).body()
        )
        val secondSessionId = UUID.fromString(second.path("sessionId").asString())
        val secondRefresh = second.path("refreshToken").asString()
        jdbc.update("UPDATE auth_refresh_token SET created_at = ?, expires_at = ? WHERE session_id = ?", Timestamp.from(Instant.now().minusSeconds(120)), past, secondSessionId)
        assertEquals(
            401,
            post("/api/v1/auth/sessions/refresh", """{"refreshToken":"$secondRefresh","deliveryMode":"BODY"}""").statusCode()
        )
    }

    @Test
    fun `production CORS preflight allows configured origin with credentials and CSRF header and rejects untrusted origins`() {
        val allowed = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/auth/sessions/refresh"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "https://app.tripventory.example")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type, x-tripventory-session, accept-language")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val allowedResponse = http.send(allowed, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, allowedResponse.statusCode())
        assertEquals("https://app.tripventory.example", allowedResponse.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertEquals("true", allowedResponse.headers().firstValue("Access-Control-Allow-Credentials").orElse(null))
        assertTrue(
            allowedResponse.headers().firstValue("Access-Control-Allow-Headers").orElse("").lowercase().contains("x-tripventory-session")
        )

        val rejected = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/auth/sessions/refresh"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type, x-tripventory-session")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val rejectedResponse = http.send(rejected, HttpResponse.BodyHandlers.ofString())
        assertNull(rejectedResponse.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test
    fun `dashboard summary enforces production OIDC auth, account isolation, and strict CORS preflight`() {
        assertEquals(401, get("/api/v1/dashboard/summary").statusCode())
        assertEquals(401, get("/api/v1/dashboard/summary", "wrong-issuer-token").statusCode())
        assertEquals(401, get("/api/v1/dashboard/summary", "wrong-audience-token").statusCode())

        val userAResponse = get("/api/v1/dashboard/summary?timeZone=UTC&year=2027", "user-a-token")
        val userBResponse = get("/api/v1/dashboard/summary?timeZone=UTC&year=2027", "user-b-token")
        assertEquals(200, userAResponse.statusCode(), userAResponse.body())
        assertEquals(200, userBResponse.statusCode(), userBResponse.body())
        val userAJson = parseJson(userAResponse.body())
        val userBJson = parseJson(userBResponse.body())
        assertEquals(2027, userAJson.path("referenceYear").asInt())
        assertEquals("UTC", userAJson.path("timeZoneId").asString())
        assertEquals(0, userAJson.path("totalFlights").asInt())
        assertEquals(0, userBJson.path("totalFlights").asInt())

        val allowedPreflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/dashboard/summary"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "https://app.tripventory.example")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", "authorization, accept")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val allowedPreflightResp = http.send(allowedPreflight, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, allowedPreflightResp.statusCode())
        assertEquals("https://app.tripventory.example", allowedPreflightResp.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertEquals("true", allowedPreflightResp.headers().firstValue("Access-Control-Allow-Credentials").orElse(null))

        val rejectedPreflight = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/dashboard/summary"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "https://evil.example")
            .header("Access-Control-Request-Method", "GET")
            .header("Access-Control-Request-Headers", "authorization")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val rejectedPreflightResp = http.send(rejectedPreflight, HttpResponse.BodyHandlers.ofString())
        assertNull(rejectedPreflightResp.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }


    private fun get(path: String, token: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .GET()
        token?.let { builder.header("Authorization", "Bearer $it") }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun delete(path: String, token: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .DELETE()
        token?.let { builder.header("Authorization", "Bearer $it") }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun post(
        path: String,
        body: String,
        bearerToken: String? = null,
        extraHeaders: Map<String, String> = emptyMap()
    ): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
        bearerToken?.let { builder.header("Authorization", "Bearer $it") }
        extraHeaders.forEach { (k, v) -> builder.header(k, v) }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun parseJson(body: String): JsonNode = objectMapper.readTree(body)

    @TestConfiguration(proxyBeanMethods = false)
    class FakeIssuerConfiguration {
        @Bean
        @Primary
        fun testJwtDecoder(): JwtDecoder = JwtDecoder { token ->
            val issuer = when (token) {
                "wrong-issuer-token" -> "https://attacker.example.test"
                "user-a-alternate-issuer-token" -> "accounts.google.com"
                else -> ISSUER
            }
            val subject = when (token) {
                "user-a-token", "user-a-alternate-issuer-token" -> "subject-a"
                "user-b-token" -> "subject-b"
                "catalogue-test-token" -> "subject-admin"
                "wrong-issuer-token" -> "subject-injected"
                "wrong-audience-token" -> "subject-wrong-audience"
                else -> throw BadJwtException("Unknown integration test token")
            }
            val email = when (subject) {
                "subject-a" -> "alice@example.test"
                "subject-b" -> "bob@example.test"
                else -> null
            }
            val name = when (subject) {
                "subject-a" -> "Alice Traveler"
                "subject-b" -> "Bob Traveler"
                else -> null
            }
            val now = Instant.now()
            val builder = Jwt.withTokenValue(token)
                .header("alg", "none")
                .claim("iss", issuer)
                .subject(subject)
                .audience(if (token == "wrong-audience-token") listOf("another-api") else listOf("tripventory-web-client.apps.googleusercontent.com"))
                .issuedAt(now.minusSeconds(1))
                .expiresAt(now.plusSeconds(60))
            if (token == "catalogue-test-token") builder.claim("scope", "tripventory.catalogue.write")
            email?.let { builder.claim("email", it) }
            name?.let { builder.claim("name", it) }
            builder.build()
        }
    }

    companion object {
        private const val ISSUER = "https://accounts.google.com"

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_security_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.security.google.allowed-issuers") { "https://accounts.google.com,accounts.google.com" }
            registry.add("tripventory.security.google.allowed-audiences") { "tripventory-web-client.apps.googleusercontent.com" }
            registry.add("tripventory.security.google.jwks-uri") { "https://www.googleapis.com/oauth2/v3/certs" }
            registry.add("tripventory.security.session.cookie-secure") { "false" }
            registry.add("tripventory.web.allowed-origins") { "https://app.tripventory.example" }
        }
    }
}
