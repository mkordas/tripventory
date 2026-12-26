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

/** TV-353: Memory Hunt lists only uncollected, set-member places inside one collected destination; it never writes a visit. */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class MemoryHuntApiIntegrationTest {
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

    private fun country(name: String) = entity("TERRITORIAL_UNIT", name).also {
        jdbc.update("INSERT INTO territorial_unit_detail(geo_entity_id, unit_kind) VALUES (?, 'SOVEREIGN_STATE')", it)
    }

    private fun sight(name: String, rank: Int?, inSet: Boolean = true): UUID = entity("ATTRACTION", name).also { sight ->
        jdbc.update("INSERT INTO place_detail(geo_entity_id, category_code) VALUES (?, 'LANDMARK')", sight)
        if (inSet) {
            val catalogId = UUID.randomUUID()
            jdbc.update("INSERT INTO sight_collection(id, collection_code, name_key, description_key) VALUES (?, ?, 'test.name', 'test.description')", catalogId, "TV353_$catalogId")
            jdbc.update("INSERT INTO collection(id, name, collection_kind, system_code, name_key) VALUES (?, 'Test sights', 'SYSTEM_SET', ?, 'test.name')", catalogId, "TV353_$catalogId")
            jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), catalogId, sight)
            jdbc.update(
                "INSERT INTO sight_catalog_entry(id, collection_id, geo_entity_id, slug, rank, category_code) VALUES (?, ?, ?, ?, ?, 'LANDMARK')",
                UUID.randomUUID(), catalogId, sight, "tv353-${UUID.randomUUID()}", rank
            )
        }
    }

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun visit(place: UUID) = assertEquals(201, call("POST", "/api/v1/visits", """{"geoEntityId":"$place","precision":"UNKNOWN"}""").statusCode())

    @Test
    fun `hunt lists unvisited set members of a collected country in rank order, pages, and never writes a visit`() {
        val home = country("Huntland")
        val foreign = country("Elsewhere")
        val city = entity("CITY", "Huntville")
        relate(home, city, "CONTAINS")
        val first = sight("First Sight", 1)
        // A second system set must add an independent label without duplicating the attraction.
        val extra = UUID.randomUUID()
        jdbc.update("INSERT INTO collection(id, name, collection_kind, system_code, name_key) VALUES (?, 'Heritage test', 'SYSTEM_SET', ?, 'test.heritage')", extra, "TV353_$extra")
        jdbc.update("INSERT INTO collection_member(id, collection_id, geo_entity_id) VALUES (?, ?, ?)", UUID.randomUUID(), extra, first)
        val second = sight("Second Sight", 2)
        val visited = sight("Visited Sight", 3)
        val outsideCity = sight("Outside Sight", 4)
        val notInSet = sight("Unlisted Sight", null, inSet = false)
        val foreignSameName = sight("First Sight", 1)
        relate(city, first, "WITHIN_CITY_BOUNDARY"); relate(city, second, "WITHIN_CITY_BOUNDARY"); relate(city, visited, "WITHIN_CITY_BOUNDARY")
        relate(home, outsideCity, "CONTAINS"); relate(home, notInSet, "CONTAINS"); relate(foreign, foreignSameName, "CONTAINS")

        // Not collected yet: nothing is offered.
        assertEquals(404, call("GET", "/api/v1/entities/$home/memory-hunt").statusCode())
        assertFalse(mapper.readTree(call("GET", "/api/v1/entities/$home").body()).path("memoryHunt").asBoolean())

        visit(visited)
        assertTrue(mapper.readTree(call("GET", "/api/v1/entities/$home").body()).path("memoryHunt").asBoolean())
        val visitsBefore = jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser)

        val page = mapper.readTree(call("GET", "/api/v1/entities/$home/memory-hunt?limit=2").also { assertEquals(200, it.statusCode(), it.body()) }.body())
        assertEquals(listOf(first.toString(), second.toString()), page.path("items").values().map { it.path("geoEntityId").asString() })
        val firstItem = page.path("items").values().first()
        assertTrue(firstItem.path("categoryCodes").values().any { it.asString() == "LANDMARK" })
        assertEquals(setOf("Test sights", "Heritage test"), firstItem.path("sets").values().map { it.path("name").asString() }.toSet())
        val next = page.path("nextCursor").asString()
        val rest = mapper.readTree(call("GET", "/api/v1/entities/$home/memory-hunt?limit=2&cursor=$next").body())
        assertEquals(listOf(outsideCity.toString()), rest.path("items").values().map { it.path("geoEntityId").asString() })
        assertTrue(rest.path("nextCursor").isMissingNode || rest.path("nextCursor").isNull)

        // Reading the hunt, however often, never creates a visit.
        repeat(2) { call("GET", "/api/v1/entities/$home/memory-hunt") }
        assertEquals(visitsBefore, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))

        // One confirmation through the normal check-in removes the place from the hunt.
        visit(first)
        val after = mapper.readTree(call("GET", "/api/v1/entities/$home/memory-hunt").body())
        assertEquals(listOf(second.toString(), outsideCity.toString()), after.path("items").values().map { it.path("geoEntityId").asString() })
        assertEquals(400, call("GET", "/api/v1/entities/$home/memory-hunt?cursor=garbage").statusCode())
    }

    @Test
    fun `a non-curated city and a place are not offered`() {
        val home = country("Huntland2")
        val city = entity("CITY", "Nowhereville")
        relate(home, city, "CONTAINS")
        val sight = sight("Quiet Sight", 1)
        relate(city, sight, "WITHIN_CITY_BOUNDARY")
        visit(sight)
        assertEquals(404, call("GET", "/api/v1/entities/$city/memory-hunt").statusCode())
        assertEquals(404, call("GET", "/api/v1/entities/$sight/memory-hunt").statusCode())
        assertFalse(mapper.readTree(call("GET", "/api/v1/entities/$city").body()).path("memoryHunt").asBoolean())
    }

    @Test
    fun `country sides are atomic and retry does not duplicate a first visit`() {
        val west = country("Huntwest")
        val east = country("Hunteast")
        val falls = sight("Border falls", 1)
        relate(west, falls, "CONTAINS")
        relate(east, falls, "CONTAINS")
        val body = """{"geoEntityId":"$falls","precision":"UNKNOWN","firstVisitOnly":true,"countryGeoEntityIds":["$west"]}"""
        val first = call("POST", "/api/v1/visits", body)
        assertEquals(201, first.statusCode(), first.body())
        val retry = call("POST", "/api/v1/visits", body)
        assertEquals(201, retry.statusCode(), retry.body())
        assertEquals(mapper.readTree(first.body()).path("id"), mapper.readTree(retry.body()).path("id"))
        // A different date or country side for a place that is already recorded is rejected, never applied or dropped silently.
        val otherDate = """{"geoEntityId":"$falls","precision":"EXACT_DAY","startsOn":"2020-05-04","endsOn":"2020-05-04","firstVisitOnly":true,"countryGeoEntityIds":["$west"]}"""
        assertEquals(409, call("POST", "/api/v1/visits", otherDate).statusCode())
        val otherSide = """{"geoEntityId":"$falls","precision":"UNKNOWN","firstVisitOnly":true,"countryGeoEntityIds":["$east"]}"""
        assertEquals(409, call("POST", "/api/v1/visits", otherSide).statusCode())
        val stored = jdbc.queryForMap("SELECT date_precision, starts_on FROM visit_episode WHERE user_id = ?", demoUser)
        assertEquals("UNKNOWN", stored["date_precision"])
        assertEquals(null, stored["starts_on"])
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))
        assertEquals(200, call("GET", "/api/v1/entities/$west/memory-hunt").statusCode())
        assertEquals(404, call("GET", "/api/v1/entities/$east/memory-hunt").statusCode())
        val invalid = sight("Invalid side", 2)
        relate(west, invalid, "CONTAINS")
        assertEquals(400, call("POST", "/api/v1/visits", """{"geoEntityId":"$invalid","precision":"UNKNOWN","firstVisitOnly":true,"countryGeoEntityIds":["$east"]}""").statusCode())
        assertEquals(1, jdbc.queryForObject("SELECT COUNT(*)::int FROM visit_episode WHERE user_id = ?", Int::class.java, demoUser))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun registerDatabase(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("memory_hunt_api_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
