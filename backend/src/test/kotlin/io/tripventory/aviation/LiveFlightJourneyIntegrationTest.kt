package io.tripventory.aviation

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class LiveFlightJourneyIntegrationTest {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun props(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.local.demo-data.enabled") { "true" }
        }
    }

    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var airportCatalog: AirportCatalog

    @org.springframework.beans.factory.annotation.Value("\${tripventory.local.user-id}")
    private lateinit var localUserId: UUID

    private val http = HttpClient.newHttpClient()
    private val json = JsonMapper.builder().build()

    @Test
    fun `journey endpoint enforces ownership and returns recorded synthetic trajectory for local demo flight`() {
        val flightId = UUID.randomUUID()
        val otherFlightId = UUID.randomUUID()
        val otherUser = UUID.randomUUID()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        val origin = airportCatalog.findByIataCode("KRK")
        val dest = airportCatalog.findByIataCode("FRA")
        assertNotNull(origin)
        assertNotNull(dest)

        val dep = Instant.parse("2026-06-10T08:00:00Z")
        val arr = Instant.parse("2026-06-10T09:50:00Z")
        insertFlight(flightId, localUserId, origin!!.geoEntityId, dest!!.geoEntityId, "LH1363", dep, arr, "COMPLETED")
        insertFlight(otherFlightId, otherUser, origin.geoEntityId, dest.geoEntityId, "LH1365", dep, arr, "COMPLETED")

        try {
            val res = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$flightId/journey")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(200, res.statusCode(), res.body())
            val body = json.readTree(res.body())
            assertEquals("RECORDED_TRAJECTORY", body.path("positionSource").asString())
            assertEquals("DEMO_SYNTHETIC", body.path("providerCode").asString())
            assertTrue(body.path("replayAvailable").asBoolean())
            assertTrue(body.path("flownTrack").size() >= 10)

            val denied = http.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/flights/$otherFlightId/journey")).GET().build(),
                HttpResponse.BodyHandlers.ofString()
            )
            assertEquals(404, denied.statusCode(), "Must not expose another user's flight journey")
        } finally {
            jdbc.update("DELETE FROM flight_live_track WHERE flight_number = 'LH1363' AND origin_iata = 'KRK' AND destination_iata = 'FRA'")
            jdbc.update("DELETE FROM flight_activity WHERE activity_id IN (?, ?)", flightId, otherFlightId)
            jdbc.update("DELETE FROM activity WHERE id IN (?, ?)", flightId, otherFlightId)
            jdbc.update("DELETE FROM app_user WHERE id = ?", otherUser)
        }
    }

    private fun insertFlight(
        id: UUID, userId: UUID, originId: UUID, destId: UUID, number: String, dep: Instant, arr: Instant, status: String
    ) {
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)",
            id, userId, Timestamp.from(dep), Timestamp.from(arr)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                   activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                   flight_status)
               VALUES (?, ?, 'MANUAL', ?, ?, ?, ?, '2026-06-10T08:00:00', 'UTC', 'Z', ?, '2026-06-10T09:50:00', 'UTC', 'Z', ?, ?)""",
            id, userId, id.toString(), number, originId, destId, Timestamp.from(dep), Timestamp.from(arr), status
        )
    }
}
