package io.tripventory.security

import io.tripventory.backend.TripventoryApplication
import io.tripventory.identity.demo.DemoSessions
import io.tripventory.testing.SharedPostgisContainer
import jakarta.servlet.Filter
import jakarta.servlet.http.Cookie
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request
import org.springframework.test.web.servlet.setup.DefaultMockMvcBuilder
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.web.context.WebApplicationContext
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.ObjectMapper
import java.nio.file.Files
import java.security.MessageDigest
import java.util.HexFormat
import java.util.UUID
import org.springframework.dao.DataIntegrityViolationException
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class])
@ActiveProfiles("test")
@Import(ProductionOidcSecurityIntegrationTest.FakeIssuerConfiguration::class)
class PrivateDemoIntegrationTest {
    @Autowired private lateinit var context: WebApplicationContext
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var mapper: ObjectMapper
    private val mvc by lazy {
        MockMvcBuilders.webAppContextSetup(context)
            .addFilters<DefaultMockMvcBuilder>(context.getBean("springSecurityFilterChain", Filter::class.java)).build()
    }
    private lateinit var account: UUID
    private val bindings = mutableMapOf<String, String>()
    private fun browserBearer(cookie: Cookie) = requireNotNull(bindings[cookie.value])

    @BeforeEach
    fun provision() {
        Files.writeString(file, hash(code))
        jdbc.update("DELETE FROM private_demo_account")
        account = UUID.randomUUID()
        bindings.clear()
        jdbc.update("INSERT INTO app_user(id,account_kind) VALUES (?,'DEMO')", account)
        jdbc.update("INSERT INTO private_demo_account(user_id,enabled) VALUES (?,true)", account)
    }

    private fun call(method: String, path: String, cookie: Cookie? = null, body: String? = null,
                     bearer: String? = if (cookie == null || path.startsWith(DemoSessions.BASE)) null else browserBearer(cookie),
                     origin: String = ORIGIN, logoutBinding: String? = null): org.springframework.mock.web.MockHttpServletResponse {
        val req = request(HttpMethod.valueOf(method), path).servletPath(path).secure(true).with {
            it.scheme = "https"
            it.serverName = "demo.example.test"
            it.serverPort = 443
            it
        }
            .header("Host", "demo.example.test").header("Origin", origin).header("X-Tripventory-Session", "1")
        if (cookie != null) req.cookie(cookie)
        if (bearer != null) req.header("Authorization", "Bearer $bearer")
        if (cookie != null && path == DemoSessions.BASE + "/logout") {
            req.header("X-Tripventory-Demo-Binding", logoutBinding ?: browserBearer(cookie).substringAfter('.'))
        }
        if (body != null) req.contentType(if (path == DemoSessions.BASE) "text/plain" else "application/json").content(body)
        return mvc.perform(req).andReturn().response
    }

    private fun login(previous: Cookie? = null): Cookie {
        val response = call("POST", DemoSessions.BASE, previous, body = code)
        assertEquals(204, response.status)
        val header = requireNotNull(response.getHeader("Set-Cookie"))
        for (attr in listOf("HttpOnly", "Secure", "SameSite=Strict", "Path=/")) assertTrue(attr in header)
        val cookie = Cookie(DemoSessions.COOKIE, header.substringBefore(';').substringAfter('='))
        val status = call("GET", DemoSessions.BASE, cookie)
        assertEquals(200, status.status)
        val data = mapper.readTree(status.contentAsString)
        assertEquals(account.toString(), data.path("accountId").asString())
        assertFalse(data.path("importEnabled").asBoolean())
        val binding = data.path("sessionBinding").asString()
        assertEquals(UUID.fromString(binding).toString(), binding)
        bindings[cookie.value] = DemoSessions.BROWSER_MODE + "." + binding
        return cookie
    }

    @Test
    fun `expired rotated disabled and revoked sessions fail closed`() {
        val path = "/api/v1/account/profile"
        assertEquals(401, call("POST", DemoSessions.BASE, body = code.lowercase()).status)
        assertEquals(403, call("POST", DemoSessions.BASE, body = code, origin = "https://other.example.test").status)
        var cookie = login()
        assertEquals(200, call("GET", path, cookie).status)
        assertEquals("no-store", call("GET", path, cookie).getHeader("Cache-Control"))
        assertEquals(403, call("PUT", path, cookie, """{"firstName":"Example"}""", origin = "null").status)
        assertEquals(401, call("GET", path, bearer = DemoSessions.BROWSER_MODE).status)
        Files.writeString(file, hash("SYNTH-ROTATED-" + code))
        assertEquals(401, call("GET", path, cookie).status)
        Files.writeString(file, hash(code))
        jdbc.update("UPDATE private_demo_session SET expires_at = now()")
        assertEquals(401, call("GET", path, cookie).status)
        cookie = login()
        jdbc.update("UPDATE private_demo_account SET enabled = false")
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM private_demo_session WHERE user_id = ?", Int::class.java, account))
        assertEquals(401, call("GET", path, cookie).status)
        assertEquals(401, call("POST", DemoSessions.BASE, body = code).status)
        // Rotation is an owner transaction: disable first, mount a new verifier everywhere, then enable.
        val rotatedCode = "SYNTH-ROTATED-" + code
        Files.writeString(file, hash(rotatedCode))
        jdbc.update("UPDATE private_demo_account SET enabled = true")
        assertEquals(401, call("GET", path, cookie).status)
        assertEquals(401, call("POST", DemoSessions.BASE, body = code).status)
        // Even a later accidental file rollback cannot resurrect any pre-disable cookie.
        Files.writeString(file, hash(code))
        assertEquals(401, call("GET", path, cookie).status)
        cookie = login()
        assertEquals(204, call("POST", DemoSessions.BASE + "/logout", cookie).status)
        assertEquals(401, call("GET", path, cookie).status)
    }

    @Test
    fun `demo history stays editable across login and isolated in both directions`() {
        var cookie = login()
        val google = "user-a-token"
        fun commit(demo: Cookie?, bearer: String): String {
            val payload = """{"operationId":"${UUID.randomUUID()}","journeys":[{"clientKey":"SYNTH","title":"Synthetic journey",
                "legs":[{"clientKey":"TEST-leg","travelMode":"HELICOPTER","dates":{"startsOn":"2020-03-01",
                "endsOn":"2020-03-03","semantics":"WINDOW"}}]}]}"""
            val result = call("POST", "/api/v1/stories/commit", demo, payload, bearer)
            assertEquals(200, result.status)
            return "/api/v1/journeys/" + mapper.readTree(result.contentAsString).path("createdJourneyIds")[0].asString()
        }
        val own = commit(cookie, browserBearer(cookie))
        val other = commit(null, google)
        assertEquals(200, call("GET", other, cookie, bearer = google).status)
        assertEquals(404, call("GET", own, cookie, bearer = google).status)
        assertEquals(401, call("GET", own, cookie, bearer = null).status)
        assertEquals(200, call("GET", "/api/v1/settings/traveller", cookie).status)
        assertEquals(200, call("PUT", "/api/v1/account/profile", cookie, """{"firstName":"Example"}""").status)
        assertEquals(404, call("GET", other, cookie).status)
        assertEquals(404, call("GET", own, bearer = google).status)
        assertEquals(404, call("DELETE", other, cookie).status)
        assertEquals(404, call("DELETE", own, bearer = google).status)
        val version = mapper.readTree(call("GET", own, cookie).contentAsString).path("rowVersion").asLong()
        assertEquals(400, call("PUT", own, cookie, """{"rowVersion":$version,"title":"Rejected",
            "legs":[{"clientKey":"test","dates":{"startsOn":"SYNTH-invalid"}}]}""").status)
        assertEquals(200, call("PUT", own, cookie, """{"rowVersion":$version,"title":"Updated synthetic journey"}""").status)
        val edited = mapper.readTree(call("GET", own, cookie).contentAsString)
        assertEquals("HELICOPTER", edited.path("legs")[0].path("travelMode").asString())
        val canonical = edited.path("legs")[0].path("time")
        assertEquals("DATE_RANGE", canonical.path("precision").asString())
        assertEquals("WINDOW", canonical.path("semantics").asString())
        assertEquals("2020-03-01", canonical.path("startsOn").asString())
        assertEquals("2020-03-03", canonical.path("endsOn").asString())
        // Simulate a row from the earlier deployed schema, then exercise the actual forward migration.
        val journeyId = UUID.fromString(own.substringAfterLast('/'))
        val migration = org.springframework.core.io.ClassPathResource("db/migration/V1288_1__canonical_journey_leg_time.sql")
        jdbc.update("""UPDATE travel_journey_leg SET time_meta = NULL, leg_dates = ?::jsonb
            WHERE journey_id = ? AND user_id = ?""",
            """{"startsOn":"today","semantics":"POINT"}""", journeyId, account)
        assertFailsWith<org.springframework.dao.DataAccessException> {
            jdbc.execute(migration.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
        }
        assertEquals(1, jdbc.queryForObject(
            "SELECT count(*) FROM travel_journey_leg WHERE journey_id = ? AND user_id = ? AND time_meta IS NULL",
            Int::class.java, journeyId, account))
        jdbc.update("""UPDATE travel_journey_leg SET time_meta = NULL, leg_dates = ?::jsonb
            WHERE journey_id = ? AND user_id = ?""",
            """{"startsOn":"2020-03-01","endsOn":"2020-03-03","semantics":"WINDOW","approximate":true}""", journeyId, account)
        jdbc.execute(migration.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
        val recovered = mapper.readTree(call("GET", own, cookie).contentAsString).path("legs")[0].path("time")
        assertEquals("DATE_RANGE", recovered.path("precision").asString())
        assertEquals("WINDOW", recovered.path("semantics").asString())
        assertTrue(recovered.path("approximate").asBoolean())
        assertEquals("2020-03-03", recovered.path("endsOn").asString())
        // Re-running the forward-only backfill must never replace a previously canonical value.
        jdbc.update("""UPDATE travel_journey_leg SET leg_dates = ?::jsonb WHERE journey_id = ? AND user_id = ?""",
            """{"startsOn":"1999-01-01","semantics":"POINT"}""", journeyId, account)
        jdbc.execute(migration.getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
        val afterReplay = mapper.readTree(call("GET", own, cookie).contentAsString).path("legs")[0].path("time")
        assertEquals(recovered, afterReplay)
        assertEquals(204, call("DELETE", own, cookie).status)
        assertEquals(200, call("POST", "$own/restore", cookie).status)
        assertEquals(204, call("POST", DemoSessions.BASE + "/logout", cookie).status)
        cookie = login()
        assertEquals("Updated synthetic journey", mapper.readTree(call("GET", own, cookie).contentAsString).path("title").asString())
        for ((method, path) in listOf("GET" to "/api/v1/account/export", "DELETE" to "/api/v1/account",
                "POST" to "/api/v1/privacy/snapshots", "GET" to "/api/v1/motion/export-facts",
                "POST" to "/api/v1/auth/sessions/google", "GET" to "/api/v1/connect/assistants",
                "GET" to "/api/v1/stories/exchange/tvx", "POST" to "/api/v1/stories/exchange/preview")) {
            assertEquals(403, call(method, path, cookie, bearer = browserBearer(cookie)).status, path)
        }
    }

    @Test
    fun `same account cookie rotation rejects old channel binding`() {
        val path = "/api/v1/account/profile"
        val first = login()
        val second = login()
        assertEquals(200, call("GET", path, first).status)
        assertEquals(200, call("GET", path, second).status)
        assertEquals(401, call("GET", path, second, bearer = browserBearer(first)).status)
        assertEquals(401, call("GET", path, first, bearer = browserBearer(second)).status)
        assertEquals(401, call("GET", path, second, bearer = DemoSessions.BROWSER_MODE).status)
        val fresh = login(second)
        assertEquals(401, call("GET", path, second).status)
        assertEquals(401, call("PUT", path, fresh, """{"firstName":"Rejected"}""", browserBearer(second)).status)
        assertEquals(409, call("POST", DemoSessions.BASE + "/logout", fresh,
            logoutBinding = browserBearer(second).substringAfter('.')).status)
        assertEquals(200, call("GET", path, fresh).status)
        assertFalse(call("GET", path, fresh).contentAsString.contains("Rejected"))
    }

    @Test
    fun `ordinary accounts cannot be converted into a demo`() {
        assertFalse(DemoSessions(jdbc, "", "").available())
        val standard = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", standard)
        assertFailsWith<DataIntegrityViolationException> {
            jdbc.update("UPDATE app_user SET account_kind='DEMO' WHERE id=?", standard)
        }
        jdbc.update("DELETE FROM private_demo_account")
        assertFailsWith<DataIntegrityViolationException> {
            jdbc.update("INSERT INTO private_demo_account(user_id,enabled) VALUES (?,true)", standard)
        }
    }

    @Test
    fun `provider imports sharing and unknown routes are denied before dispatch`() {
        val cookie = login()
        val id = UUID.randomUUID()
        for ((method, path) in listOf(
            "POST" to "/flights/search", "POST" to "/flights/search-by-number", "POST" to "/flights",
            "GET" to "/flights/$id/journey", "POST" to "/flights/$id/journey",
            "POST" to "/flights/$id/detail-times", "POST" to "/flights/$id/live-state",
            "POST" to "/stories/parse", "POST" to "/stories/recompute", "POST" to "/stories/drafts/$id/chunks",
            "POST" to "/stories/drafts/$id/retry", "POST" to "/stories/drafts/$id/parse",
            "POST" to "/proposals/travel-text", "POST" to "/proposals/$id/flights",
            "POST" to "/imports/flights/csv/preview", "POST" to "/imports/gmail/connect",
            "POST" to "/visits/auto/consent-epochs", "POST" to "/road-trips/recordings",
            "POST" to "/road-trips/$id/points", "POST" to "/road-trips/gpx/preview",
            "POST" to "/stories/import-place", "POST" to "/stories/exchange/preview",
            "GET" to "/road-trips/$id/gpx", "GET" to "/flights/future-provider-route"
        )) {
            assertEquals(403, call(method, "/api/v1" + path, cookie, body = if (method == "POST") "{}" else null).status, path)
        }
        val status = mapper.readTree(call("GET", "/api/v1/stories/status", cookie).contentAsString)
        assertFalse(status.path("available").asBoolean())
        assertFalse(status.path("flightLookupAvailable").asBoolean())
        assertEquals(403, call("POST", "/api/v1/sync/mutations", cookie,
            """{"clientMutationId":"${UUID.randomUUID()}","mutationType":"FLIGHT_SELECT"}""").status)
    }

    companion object {
        const val ORIGIN = "https://demo.example.test"
        private val code = "SYNTH-demo-" + "A".repeat(34)
        private val file = Files.createTempFile("demo-test-verifier", ".txt")
        private fun hash(value: String) = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.encodeToByteArray()))
        @AfterAll @JvmStatic fun cleanup() { Files.deleteIfExists(file) }
        @DynamicPropertySource @JvmStatic fun settings(reg: DynamicPropertyRegistry) {
            reg.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_private_demo_test") }
            reg.add("spring.datasource.username") { SharedPostgisContainer.username }
            reg.add("spring.datasource.password") { SharedPostgisContainer.password }
            reg.add("tripventory.demo.origin") { ORIGIN }
            reg.add("tripventory.demo.verifier-file") { file.toString() }
            reg.add("tripventory.security.google.allowed-audiences") { "tripventory-web-client.apps.googleusercontent.com" }
        }
    }
}
