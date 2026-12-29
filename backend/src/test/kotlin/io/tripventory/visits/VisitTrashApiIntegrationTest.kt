package io.tripventory.visits

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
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
class VisitTrashApiIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val mapper = ObjectMapper()
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
    }

    private fun cityId() = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' ORDER BY canonical_name LIMIT 1", UUID::class.java)

    private fun call(method: String, path: String, body: String? = null): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .method(method, body?.let { HttpRequest.BodyPublishers.ofString(it) } ?: HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun createVisit(): tools.jackson.databind.JsonNode {
        val created = call("POST", "/api/v1/visits", """{"geoEntityId":"${cityId()}","precision":"EXACT_DAY","startsOn":"2025-05-01","endsOn":"2025-05-01"}""")
        assertEquals(201, created.statusCode(), created.body())
        return mapper.readTree(created.body())
    }

    @Test
    fun `visit can be edited with row version then soft-deleted listed in trash and restored`() {
        val visit = createVisit()
        val id = visit["id"].asString()
        val activityId = visit["activityId"].asString()

        val edited = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${visit["rowVersion"].asLong()},"precision":"MONTH","startsOn":"2025-05-01","endsOn":"2025-05-31","notes":"great"}""")
        assertEquals(200, edited.statusCode(), edited.body())
        assertEquals("MONTH", mapper.readTree(edited.body())["precision"].asString())

        val stale = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${visit["rowVersion"].asLong()},"precision":"UNKNOWN"}""")
        assertEquals(409, stale.statusCode())
        val unknown = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${mapper.readTree(edited.body())["rowVersion"].asLong()},"precision":"UNKNOWN"}""")
        assertEquals(200, unknown.statusCode(), unknown.body())
        assertEquals("great", mapper.readTree(unknown.body())["notes"].asString())

        assertEquals(204, call("DELETE", "/api/v1/visits/$id").statusCode())
        assertEquals(404, call("DELETE", "/api/v1/visits/$id").statusCode())
        assertEquals(0, mapper.readTree(call("GET", "/api/v1/visits").body()).size())
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE id = ?::uuid", Int::class.java, id), "rows are preserved")

        val trash = mapper.readTree(call("GET", "/api/v1/activities/trash").body())
        assertEquals(1, trash.size())
        assertEquals(activityId, trash[0]["activityId"].asString())
        assertEquals("VISIT", trash[0]["activityType"].asString())

        assertEquals(200, call("POST", "/api/v1/activities/$activityId/restore").statusCode())
        assertEquals(1, mapper.readTree(call("GET", "/api/v1/visits").body()).size())
        assertEquals(0, mapper.readTree(call("GET", "/api/v1/activities/trash").body()).size())
        assertEquals(404, call("POST", "/api/v1/activities/$activityId/restore").statusCode())
    }

    @Test
    fun `country sides must be real ancestors of the visited place and capped`() {
        val visit = createVisit()
        val id = visit["id"].asString()
        val unrelated = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'TERRITORIAL_UNIT' ORDER BY canonical_name LIMIT 1", UUID::class.java)
        val isAncestor = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM geo_entity_relationship WHERE parent_geo_entity_id = ? AND child_geo_entity_id = ?)", Boolean::class.java, unrelated, cityId())
        if (isAncestor != true) {
            val rejected = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${visit["rowVersion"].asLong()},"precision":"UNKNOWN","countryGeoEntityIds":["$unrelated"]}""")
            assertEquals(400, rejected.statusCode(), rejected.body())
        }
        // A second side that is not a real ancestor is rejected too (a visit may carry several real sides, not arbitrary ones).
        val notAncestor = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${visit["rowVersion"].asLong()},"precision":"UNKNOWN","countryGeoEntityIds":["$unrelated","${UUID.randomUUID()}"]}""")
        assertEquals(400, notAncestor.statusCode(), notAncestor.body())
        val tooMany = call("PATCH", "/api/v1/visits/$id", """{"rowVersion":${visit["rowVersion"].asLong()},"precision":"UNKNOWN","countryGeoEntityIds":[${(1..9).joinToString(",") { "\"${UUID.randomUUID()}\"" }}]}""")
        assertEquals(400, tooMany.statusCode(), tooMany.body())
    }

    @Test
    fun `trash only holds the last 30 days and restore refuses expired items`() {
        val visit = createVisit()
        val activityId = visit["activityId"].asString()
        assertEquals(204, call("DELETE", "/api/v1/visits/${visit["id"].asString()}").statusCode())
        jdbc.update("UPDATE activity SET deleted_at = now() - interval '31 days' WHERE id = ?::uuid", activityId)
        assertEquals(0, mapper.readTree(call("GET", "/api/v1/activities/trash").body()).size())
        assertEquals(404, call("POST", "/api/v1/activities/$activityId/restore").statusCode())
    }

    @Test
    fun `restore of a timed activity is rejected when it now overlaps a live activity`() {
        val a = UUID.randomUUID()
        val b = UUID.randomUUID()
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'OTHER_TRANSPORT', 'COMPLETED', '2025-01-01T10:00Z', '2025-01-01T12:00Z')", a, demoUser)
        jdbc.update("INSERT INTO activity(id, user_id, activity_type, status, deleted_at, status_before_delete, occupied_start_at, occupied_end_at) VALUES (?, ?, 'OTHER_TRANSPORT', 'SOFT_DELETED', now(), 'COMPLETED', '2025-01-01T11:00Z', '2025-01-01T13:00Z')", b, demoUser)
        assertEquals(409, call("POST", "/api/v1/activities/$b/restore").statusCode())
        jdbc.update("INSERT INTO activity_relation(id, user_id, activity_id, related_activity_id, relation_type) VALUES (?, ?, ?, ?, 'EXPLICITLY_RELATED')", UUID.randomUUID(), demoUser, a, b)
        assertEquals(200, call("POST", "/api/v1/activities/$b/restore").statusCode())
    }

    @Test
    fun `trash distinguishes same-day flights and never lists another owner's route`() {
        val otherUser = UUID.randomUUID()
        val lineageId = UUID.randomUUID()
        val ids = List(3) { UUID.randomUUID() }
        val day = java.time.LocalDate.of(2025, 5, 1)
        fun airport(code: String): UUID = requireNotNull(jdbc.queryForObject(
            "SELECT geo_entity_id FROM airport_detail WHERE trim(current_iata_code) = ?", UUID::class.java, code,
        ))
        fun seed(id: UUID, owner: UUID, from: String, to: String, number: String) {
            jdbc.update(
                """INSERT INTO activity(id, user_id, activity_type, status, deleted_at, status_before_delete)
                   VALUES (?, ?, 'FLIGHT', 'SOFT_DELETED', now(), 'COMPLETED')""".trimIndent(),
                id, owner,
            )
            jdbc.update(
                """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                     origin_airport_id, destination_airport_id, scheduled_departure_date, scheduled_arrival_date,
                     time_precision, flight_status)
                   VALUES (?, ?, 'MANUAL', ?, ?, ?, ?, ?, ?, 'DATE_ONLY', 'COMPLETED')""".trimIndent(),
                id, owner, id.toString(), number, airport(from), airport(to), day, day,
            )
        }
        try {
            jdbc.update("INSERT INTO app_user(id) VALUES (?)", otherUser)
            seed(ids[0], demoUser, "KRK", "FRA", "LH1363")
            seed(ids[1], demoUser, "KRK", "CDG", "AF1879")
            seed(ids[2], otherUser, "FRA", "CDG", "LH1020")
            // The one-day alias matches the recorded local day, but not the previous UTC day.
            jdbc.update(
                """INSERT INTO geo_entity_identifier(id, geo_entity_id, identifier_type, identifier_value, valid_from, valid_to)
                   VALUES (?, ?, 'IATA_LINEAGE', 'QZZ', ?, ?)""".trimIndent(),
                lineageId, airport("KRK"), day, day,
            )
            jdbc.update(
                """UPDATE flight_activity SET time_precision = 'EXACT_INSTANT',
                     scheduled_departure_date = NULL, scheduled_arrival_date = NULL,
                     scheduled_departure_local = TIMESTAMP '2025-05-01 00:30:00',
                     scheduled_departure_zone = 'Europe/Warsaw', scheduled_departure_offset = '+02:00',
                     scheduled_departure_at = TIMESTAMPTZ '2025-04-30 22:30:00+00',
                     scheduled_arrival_local = TIMESTAMP '2025-05-01 02:10:00',
                     scheduled_arrival_zone = 'Europe/Berlin', scheduled_arrival_offset = '+02:00',
                     scheduled_arrival_at = TIMESTAMPTZ '2025-05-01 00:10:00+00'
                   WHERE activity_id = ? AND user_id = ?""".trimIndent(),
                ids[0], demoUser,
            )
            val trash = call("GET", "/api/v1/activities/trash")
            assertEquals(200, trash.statusCode(), trash.body())
            val rows = mapper.readTree(trash.body()).associateBy { it["activityId"].asString() }
            assertEquals(ids.take(2).map(UUID::toString).toSet(), rows.keys)
            val summary = requireNotNull(rows[ids[0].toString()])["flightSummary"]
            assertEquals("QZZ", summary["originCode"].asString(), "Use the historical code on the local departure day")
            assertEquals("FRA", summary["destinationCode"].asString())
            assertEquals("2025-05-01", summary["departureDay"].asString())
            assertEquals("LH1363", summary["flightNumber"].asString())
            val datedSummary = requireNotNull(rows[ids[1].toString()])["flightSummary"]
            assertEquals("CDG", datedSummary["destinationCode"].asString())
            assertEquals("2025-05-01", datedSummary["departureDay"].asString())
            assertEquals(404, call("POST", "/api/v1/activities/${ids[2]}/restore").statusCode())
            assertEquals(200, call("POST", "/api/v1/activities/${ids[1]}/restore").statusCode())
            val remainingResponse = call("GET", "/api/v1/activities/trash")
            assertEquals(200, remainingResponse.statusCode(), remainingResponse.body())
            val remaining = mapper.readTree(remainingResponse.body())
            assertTrue(remaining.isArray, remainingResponse.body())
            assertEquals(1, remaining.size(), remainingResponse.body())
            assertEquals(ids[0].toString(), remaining[0].required("activityId").asString())
        } finally {
            jdbc.update("DELETE FROM geo_entity_identifier WHERE id = ?", lineageId)
            for (id in ids) jdbc.update("DELETE FROM flight_activity WHERE activity_id = ?", id)
            for (id in ids) jdbc.update("DELETE FROM activity WHERE id = ?", id)
            jdbc.update("DELETE FROM app_user WHERE id = ?", otherUser)
        }
    }

    @Test
    fun `CORS preflight allows PATCH and DELETE for the local web origin`() {
        for (method in listOf("PATCH", "DELETE")) {
            val response = client.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/visits/${UUID.randomUUID()}")).method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                    .header("Origin", "http://127.0.0.1:8080").header("Access-Control-Request-Method", method)
                    .header("Access-Control-Request-Headers", "content-type").build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(200, response.statusCode())
            assertTrue(response.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains(method))
        }
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("visit_trash_api_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
