package io.tripventory.aviation

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportCatalog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.postgresql.PostgreSQLContainer
import org.testcontainers.utility.DockerImageName
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class AirportConnectionsIntegrationTest {
    @LocalServerPort private var port: Int = 0
    @Autowired private lateinit var jdbc: JdbcTemplate
    @Autowired private lateinit var airportCatalog: AirportCatalog

    private val mapper = ObjectMapper()
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val localUserId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUserId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private var day = 0L

    @BeforeEach
    fun clean() {
        for (uid in listOf(localUserId, otherUserId)) {
            jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
        day = 0
    }

    @Test
    fun `groups own actual flights by other endpoint with separate directions and ignores non actual rows`() {
        // Hub plus three other catalogue airports; codes are read back so the test does not depend on which airports are seeded.
        val waw = airportId("KRK")
        val others = jdbc.query(
            "SELECT geo_entity_id, btrim(current_iata_code) AS code FROM airport_detail WHERE current_iata_code IS NOT NULL AND btrim(current_iata_code) <> '' AND btrim(current_iata_code) <> 'KRK' ORDER BY code LIMIT 3",
            { rs, _ -> rs.getObject("geo_entity_id", UUID::class.java) to rs.getString("code") }
        )
        require(others.size == 3) { "Catalogue needs three airports besides KRK" }
        val (lhr, lhrCode) = others[0]; val (ams, amsCode) = others[1]; val (man, manCode) = others[2]
        flight(localUserId, waw, lhr, "COMPLETED"); flight(localUserId, waw, lhr, "COMPLETED"); flight(localUserId, lhr, waw, "COMPLETED")
        flight(localUserId, waw, ams, "COMPLETED")
        flight(localUserId, waw, ams, "DIVERTED", actual = man)       // counts at the actual landing
        flight(localUserId, waw, ams, "DIVERTED")                     // no landing recorded: unknown, excluded
        flight(localUserId, waw, ams, "PLANNED"); flight(localUserId, waw, ams, "CANCELLED")
        flight(otherUserId, waw, ams, "COMPLETED")                    // another account never leaks in
        val deleted = flight(localUserId, waw, ams, "COMPLETED")
        jdbc.update("UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED' WHERE id = ?", deleted)
        val duplicateAt = Instant.parse("2025-03-01T08:00:00Z")
        flight(localUserId, waw, ams, "COMPLETED", depAt = duplicateAt); flight(localUserId, waw, ams, "COMPLETED", depAt = duplicateAt)

        val body = mapper.readTree(get("/api/v1/airports/$waw/connections").body())
        val neighbors = body["neighbors"]
        assertEquals(lhrCode, neighbors[0]["otherIataCode"].asString())
        assertEquals(2, neighbors[0]["outboundCount"].asInt()); assertEquals(1, neighbors[0]["inboundCount"].asInt())
        assertEquals(amsCode, neighbors[1]["otherIataCode"].asString())
        assertEquals(2, neighbors[1]["outboundCount"].asInt()) // one distinct completed + the de-duplicated import
        assertEquals(manCode, neighbors[2]["otherIataCode"].asString())
        assertEquals(0, body["remainingDistinct"].asInt())
        assertEquals(1, body["unknownEndpointFlights"].asInt())

        val page = mapper.readTree(get("/api/v1/airports/$waw/connections/$lhr/flights?size=2").body())
        assertEquals(3, page["totalCount"].asInt()); assertEquals(2, page["items"].size()); assertEquals(true, page["hasNext"].asBoolean())
    }

    private fun airportId(iata: String): UUID = airportCatalog.findByIataCode(iata)!!.geoEntityId

    private fun flight(userId: UUID, origin: UUID, dest: UUID, status: String, actual: UUID? = null, depAt: Instant? = null): UUID {
        val id = UUID.randomUUID()
        val dep = depAt ?: Instant.parse("2024-01-01T08:00:00Z").plusSeconds(86_400 * ++day)
        val arr = dep.plusSeconds(7_200)
        val generic = when (status) { "COMPLETED", "DIVERTED" -> "COMPLETED"; "CANCELLED" -> "CANCELLED"; else -> "PLANNED" }
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at, created_at) VALUES (?, ?, 'FLIGHT', ?, ?, ?, now())",
            id, userId, generic, Timestamp.from(dep), Timestamp.from(arr)
        )
        jdbc.update(
            """INSERT INTO flight_activity(activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 origin_airport_id, destination_airport_id, actual_destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, flight_status)
               VALUES (?, ?, 'CSV_IMPORT', ?, 'XX1', ?, ?, ?, ?, 'UTC', '+00:00', ?, ?, 'UTC', '+00:00', ?, ?)""",
            id, userId, "cand-$id", origin, dest, actual,
            LocalDateTime.ofInstant(dep, ZoneOffset.UTC), Timestamp.from(dep), LocalDateTime.ofInstant(arr, ZoneOffset.UTC), Timestamp.from(arr), status
        )
        return id
    }

    private fun get(path: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build(), HttpResponse.BodyHandlers.ofString()
    )

    companion object {
        @field:Container @JvmField
        val postgis: PostgreSQLContainer = PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test").withUsername("tripventory").withPassword("tripventory-test")

        @JvmStatic @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgis::getJdbcUrl)
            registry.add("spring.datasource.username", postgis::getUsername)
            registry.add("spring.datasource.password", postgis::getPassword)
        }
    }
}
