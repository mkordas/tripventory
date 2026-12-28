package io.tripventory.identity

import io.tripventory.backend.TripventoryApplication
import io.tripventory.identity.application.UserProfileService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.springframework.dao.DataIntegrityViolationException
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID

/** TV-378: first name rules (Google fill, user wins, clear refills) and the own-profile endpoint. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class ProfileFirstNameIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var profiles: UserProfileService
    private val http: HttpClient = HttpClient.newHttpClient()
    private val localUserId: UUID = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUserId: UUID = UUID.fromString("88888888-8888-4888-8888-888888888881")

    @BeforeEach
    fun reset() {
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
        jdbc.update("UPDATE app_user SET first_name = NULL, first_name_source = NULL WHERE id IN (?, ?)", localUserId, otherUserId)
    }

    private fun uri(path: String) = URI.create("http://localhost:$port$path")
    private fun put(json: String) = http.send(
        HttpRequest.newBuilder(uri("/api/v1/account/profile")).header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(json)).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    @Test
    fun `local profile starts empty`() {
        val resp = http.send(HttpRequest.newBuilder(uri("/api/v1/account/profile")).GET().build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(200, resp.statusCode())
        assertEquals("no-store", resp.headers().firstValue("Cache-Control").orElse(null))
        assertNull(profiles.get(localUserId).firstName)
    }

    @Test
    fun `google value fills then user edit survives later sign-ins`() {
        profiles.syncFromGoogle(otherUserId, "Zoë")
        assertEquals("Zoë", profiles.get(otherUserId).firstName)
        assertEquals("GOOGLE", profiles.get(otherUserId).firstNameSource)

        profiles.update(otherUserId, "Zo")
        profiles.syncFromGoogle(otherUserId, "Zoë")
        assertEquals("Zo", profiles.get(otherUserId).firstName)
        assertEquals("USER", profiles.get(otherUserId).firstNameSource)

        profiles.update(otherUserId, "  ")
        assertNull(profiles.get(otherUserId).firstName)
        profiles.syncFromGoogle(otherUserId, "Zoë")
        assertEquals("Zoë", profiles.get(otherUserId).firstName)
    }

    @Test
    fun `missing google claim leaves the stored name untouched`() {
        profiles.syncFromGoogle(otherUserId, "Ana")
        profiles.syncFromGoogle(otherUserId, null)
        assertEquals("Ana", profiles.get(otherUserId).firstName)
    }

    @Test
    fun `diacritics and surrogate pairs round-trip and long input is rejected`() {
        val name = "Łukasz 😀 Ñandú"
        assertEquals(200, put("""{"firstName":"$name"}""").statusCode())
        assertEquals(name, profiles.get(localUserId).firstName)
        val tooLong = put("""{"firstName":"${"a".repeat(101)}"}""")
        assertEquals(400, tooLong.statusCode())
        assertTrue(tooLong.body().contains("100"))
        assertEquals(name, profiles.get(localUserId).firstName)
    }

    @Test
    fun `endpoint only touches the caller and clear works`() {
        profiles.update(otherUserId, "Other")
        assertEquals(200, put("""{"firstName":"Mine"}""").statusCode())
        assertEquals("Other", profiles.get(otherUserId).firstName)
        assertEquals(200, put("""{"firstName":null}""").statusCode())
        assertNull(profiles.get(localUserId).firstName)
        assertEquals("Other", profiles.get(otherUserId).firstName)
    }

    @Test
    fun `local reset cannot register a standard fixture as demo or erase a different demo account`() {
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update("INSERT INTO private_demo_account(user_id,enabled) VALUES (?,true)", localUserId)
        }
        val demoId = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id, account_kind) VALUES (?, 'DEMO')", demoId)
        try {
            jdbc.update("INSERT INTO private_demo_account(user_id,enabled) VALUES (?,true)", demoId)
            jdbc.update(
                """INSERT INTO private_demo_session(digest,user_id,browser_binding,generation,expires_at)
                   VALUES (?, ?, ?, ?, now() + interval '1 minute')""",
                ByteArray(32), demoId, UUID.randomUUID(), ByteArray(32),
            )
            repeat(2) {
                val req = HttpRequest.newBuilder(uri("/__test/reset")).POST(HttpRequest.BodyPublishers.noBody()).build()
                assertEquals(204, http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode())
                for (table in listOf("private_demo_account", "private_demo_session")) {
                    assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, localUserId))
                    assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM $table WHERE user_id = ?", Int::class.java, demoId))
                }
            }
        } finally {
            jdbc.update("DELETE FROM app_user WHERE id = ?", demoId)
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_profile_first_name_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
