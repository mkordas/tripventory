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

    @BeforeEach
    fun provision() {
        Files.writeString(file, hash(code))
        jdbc.update("DELETE FROM private_demo_account")
        account = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?)", account)
        jdbc.update("INSERT INTO private_demo_account(user_id,enabled) VALUES (?,true)", account)
    }

    private fun call(method: String, path: String, cookie: Cookie? = null, body: String? = null,
                     bearer: String? = if (cookie == null || path.startsWith(DemoSessions.BASE)) null else DemoSessions.BROWSER_MODE,
                     origin: String = ORIGIN): org.springframework.mock.web.MockHttpServletResponse {
        val req = request(HttpMethod.valueOf(method), path).servletPath(path).secure(true).with {
            it.scheme = "https"
            it.serverName = "demo.example.test"
            it.serverPort = 443
            it
        }
            .header("Host", "demo.example.test").header("Origin", origin).header("X-Tripventory-Session", "1")
        if (cookie != null) req.cookie(cookie)
        if (bearer != null) req.header("Authorization", "Bearer $bearer")
        if (body != null) req.contentType(if (path == DemoSessions.BASE) "text/plain" else "application/json").content(body)
        return mvc.perform(req).andReturn().response
    }

    private fun login(): Cookie {
        val response = call("POST", DemoSessions.BASE, body = code)
        assertEquals(204, response.status)
        val header = requireNotNull(response.getHeader("Set-Cookie"))
        for (attr in listOf("HttpOnly", "Secure", "SameSite=Strict", "Path=/")) assertTrue(attr in header)
        return Cookie(DemoSessions.COOKIE, header.substringBefore(';').substringAfter('='))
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
        assertEquals(401, call("GET", path, cookie).status)
        assertEquals(401, call("POST", DemoSessions.BASE, body = code).status)
        jdbc.update("UPDATE private_demo_account SET enabled = true")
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
        val own = commit(cookie, DemoSessions.BROWSER_MODE)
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
        assertEquals("WINDOW", edited.path("legs")[0].path("dates").path("semantics").asString())
        assertEquals(204, call("DELETE", own, cookie).status)
        assertEquals(200, call("POST", "$own/restore", cookie).status)
        assertEquals(204, call("POST", DemoSessions.BASE + "/logout", cookie).status)
        cookie = login()
        assertEquals("Updated synthetic journey", mapper.readTree(call("GET", own, cookie).contentAsString).path("title").asString())
        for ((method, path) in listOf("GET" to "/api/v1/account/export", "DELETE" to "/api/v1/account",
                "POST" to "/api/v1/privacy/snapshots", "GET" to "/api/v1/motion/export-facts",
                "POST" to "/api/v1/auth/sessions/google", "GET" to "/api/v1/connect/assistants")) {
            assertEquals(403, call(method, path, cookie, bearer = DemoSessions.BROWSER_MODE).status, path)
        }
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
