package io.tripventory.geography

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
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
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class EntityDetailApiIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val mapper = ObjectMapper()
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
    }

    private fun entity(type: String, name: String): UUID = UUID.randomUUID().also {
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, ?, ?)", it, type, name)
    }

    private fun relate(parent: UUID, child: UUID, type: String) = jdbc.update(
        "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, ?, 'TEST')",
        UUID.randomUUID(), parent, child, type
    )

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    @Test
    fun `card shows read-time parents with cascade preview and the caller's own visits`() {
        val country = entity("TERRITORIAL_UNIT", "Testland")
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind) VALUES (?, 'SOVEREIGN_STATE')", country)
        val city = entity("CITY", "Testville")
        val sight = entity("ATTRACTION", "Test Tower")
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code, annual_visitors, visitors_source) VALUES (?, 'LANDMARK', 3000, 'Test authority 2024')", sight)
        relate(country, city, "CONTAINS")
        relate(city, sight, "WITHIN_CITY_BOUNDARY")

        val before = mapper.readTree(call("GET", "/api/v1/entities/$sight").also { assertEquals(200, it.statusCode(), it.body()) }.body())
        assertEquals("Test Tower", before["name"].asText())
        assertEquals("ATTRACTION", before["entityType"].asText())
        assertEquals("MYTHIC", before.path("rarityTier").asText())
        assertTrue(before.path("rarityBecause").asText().contains("Test authority 2024"))
        assertFalse(before.path("visited").asBoolean())
        assertEquals(listOf("Testville", "Testland"), before.path("ancestors").values().map { it.path("name").asText() })
        assertTrue(before.path("cascade").values().all { !it.path("alreadyCollected").asBoolean() })
        assertEquals(0, before.path("countrySides").size())

        val created = call("POST", "/api/v1/visits", """{"geoEntityId":"$sight","precision":"UNKNOWN"}""")
        assertEquals(201, created.statusCode(), created.body())

        val after = mapper.readTree(call("GET", "/api/v1/entities/$sight").body())
        assertTrue(after.path("visited").asBoolean())
        assertEquals(1, after.path("visits").size())
        // The city is now collected through the attraction at read time; no synthetic visit row was written (RV-01).
        assertEquals(2, after.path("cascade").size())
        assertTrue(after.path("cascade").values().all { it.path("alreadyCollected").asBoolean() }, after.path("cascade").toString())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))

        val cityCard = mapper.readTree(call("GET", "/api/v1/entities/$city").body())
        assertEquals(listOf("Test Tower"), cityCard.path("children").values().map { it.path("name").asText() })
        assertTrue(cityCard.path("rarityTier").isMissingNode || cityCard.path("rarityTier").isNull)
    }

    @Test
    fun `unknown entity is a 404`() {
        assertEquals(404, call("GET", "/api/v1/entities/${UUID.randomUUID()}").statusCode())
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
