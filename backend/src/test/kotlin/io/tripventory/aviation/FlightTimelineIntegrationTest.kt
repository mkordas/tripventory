package io.tripventory.aviation

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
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
import java.util.UUID

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FlightTimelineIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var airportCatalog: AirportCatalog

    @Autowired
    private lateinit var oidcIdentities: OidcIdentityRepository

    private val mapper = ObjectMapper()
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val localUserId = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @BeforeEach
    fun cleanActivities() {
        val otherUserId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        for (uid in listOf(localUserId, otherUserId)) {
            jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", uid)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", uid)
        }
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", localUserId)
    }

    @Test
    fun `timeline paginates stably, respects timezone year boundaries, filters, and isolates accounts`() {
        val krk = airportId("KRK")
        val fra = airportId("FRA")
        val cdg = airportId("CDG")
        val fmn = airportId("FMN")

        // Flight 1: 2026-12-31T23:30-05:00 in America/New_York -> 2027-01-01T04:30:00Z in UTC
        val nycBoundaryId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000001")
        insertFlight(
            activityId = nycBoundaryId,
            userId = localUserId,
            flightNumber = "LO026",
            marketingCarrier = "LO",
            operatingCarrier = "LO",
            originId = cdg,
            destinationId = krk,
            actualDestinationId = null,
            status = "COMPLETED",
            providerCode = "CSV_IMPORT",
            depLocal = LocalDateTime.of(2026, 12, 31, 23, 30),
            depZone = "America/New_York",
            depOffset = "-05:00",
            depUtc = Instant.parse("2027-01-01T04:30:00Z"),
            arrLocal = LocalDateTime.of(2027, 1, 1, 13, 30),
            arrZone = "Europe/Warsaw",
            arrOffset = "+01:00",
            arrUtc = Instant.parse("2027-01-01T12:30:00Z"),
            createdAt = Instant.parse("2027-01-02T10:00:00Z"),
            actualDepSource = "MANUAL_USER"
        )

        // Two flights sharing the exact same departure instant to verify deterministic tie-breaker ordering
        val sameInstant = Instant.parse("2026-06-15T06:00:00Z")
        val tieLowId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000002")
        val tieHighId = UUID.fromString("aaaaaaaa-0000-4000-8000-000000000003")

        insertFlight(
            activityId = tieLowId,
            userId = localUserId,
            flightNumber = "LH134",
            marketingCarrier = "LH",
            operatingCarrier = "LH",
            originId = krk,
            destinationId = fra,
            actualDestinationId = fmn,
            status = "DIVERTED",
            providerCode = "DEMO",
            depLocal = LocalDateTime.of(2026, 6, 15, 8, 0),
            depZone = "Europe/Warsaw",
            depOffset = "+02:00",
            depUtc = sameInstant,
            arrLocal = LocalDateTime.of(2026, 6, 15, 9, 45),
            arrZone = "Europe/Berlin",
            arrOffset = "+02:00",
            arrUtc = Instant.parse("2026-06-15T07:45:00Z"),
            createdAt = Instant.parse("2026-06-01T10:00:00Z"),
            actualDestSource = "MANUAL_USER"
        )

        insertFlight(
            activityId = tieHighId,
            userId = localUserId,
            flightNumber = "LO381",
            marketingCarrier = "LO",
            operatingCarrier = "LX",
            originId = krk,
            destinationId = fra,
            actualDestinationId = null,
            status = "PLANNED",
            providerCode = "DEMO",
            depLocal = LocalDateTime.of(2026, 6, 15, 8, 0),
            depZone = "Europe/Warsaw",
            depOffset = "+02:00",
            depUtc = sameInstant,
            arrLocal = LocalDateTime.of(2026, 6, 15, 9, 45),
            arrZone = "Europe/Berlin",
            arrOffset = "+02:00",
            arrUtc = Instant.parse("2026-06-15T07:45:00Z"),
            createdAt = Instant.parse("2026-06-01T10:00:00Z")
        )

        // Another user's flight must never appear
        val otherUserId = UUID.fromString("22222222-2222-4222-8222-222222222222")
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUserId)
        insertFlight(
            activityId = UUID.fromString("bbbbbbbb-0000-4000-8000-000000000001"),
            userId = otherUserId,
            flightNumber = "AF100",
            marketingCarrier = "AF",
            operatingCarrier = "AF",
            originId = krk,
            destinationId = fra,
            actualDestinationId = null,
            status = "COMPLETED",
            providerCode = "DEMO",
            depLocal = LocalDateTime.of(2025, 8, 1, 10, 0),
            depZone = "Europe/Warsaw",
            depOffset = "+02:00",
            depUtc = Instant.parse("2025-08-01T08:00:00Z"),
            arrLocal = LocalDateTime.of(2025, 8, 1, 12, 0),
            arrZone = "Europe/Berlin",
            arrOffset = "+02:00",
            arrUtc = Instant.parse("2025-08-01T10:00:00Z"),
            createdAt = Instant.parse("2025-08-01T07:00:00Z")
        )

        // 1. Pagination with size=2: page 0 -> [nycBoundaryId, tieHighId], page 1 -> [tieLowId]
        val page0Resp = get("/api/v1/flights/timeline?page=0&size=2")
        assertEquals(200, page0Resp.statusCode())
        val page0 = mapper.readTree(page0Resp.body())
        assertEquals(3L, page0["totalCount"].asLong())
        assertTrue(page0["hasNext"].asBoolean())
        assertEquals(
            listOf(nycBoundaryId.toString(), tieHighId.toString()),
            (0 until page0["items"].size()).map { page0["items"][it]["id"].asString() }
        )
        assertEquals(
            listOf("LH", "LO", "LX"),
            (0 until page0["availableAirlines"].size()).map { page0["availableAirlines"][it].asString() }
        )
        assertEquals(
            listOf("CDG", "FMN", "FRA", "KRK"),
            (0 until page0["availableAirports"].size()).map { page0["availableAirports"][it].asString() }
        )

        val page1Resp = get("/api/v1/flights/timeline?page=1&size=2")
        assertEquals(200, page1Resp.statusCode())
        val page1 = mapper.readTree(page1Resp.body())
        assertFalse(page1["hasNext"].asBoolean())
        assertEquals(listOf(tieLowId.toString()), (0 until page1["items"].size()).map { page1["items"][it]["id"].asString() })
        assertEquals("MANUAL_USER", page1["items"][0]["provenance"]["actualDestinationSource"].asString())

        // 2. Timezone boundary: year=2026 in UTC excludes nycBoundaryId (2027-01-01T04:30:00Z),
        //    whereas year=2026 in America/New_York includes nycBoundaryId (2026-12-31T23:30-05:00).
        val utc2026 = mapper.readTree(get("/api/v1/flights/timeline?year=2026&timeZone=UTC").body())
        assertEquals(2L, utc2026["totalCount"].asLong())
        assertEquals(
            listOf(2027, 2026),
            (0 until utc2026["availableYears"].size()).map { utc2026["availableYears"][it].asInt() }
        )

        val nyc2026 = mapper.readTree(get("/api/v1/flights/timeline?year=2026&timeZone=America/New_York").body())
        assertEquals(3L, nyc2026["totalCount"].asLong())
        assertEquals(
            listOf(2026),
            (0 until nyc2026["availableYears"].size()).map { nyc2026["availableYears"][it].asInt() }
        )

        // 3. CDG occurs only as a scheduled origin; FMN occurs only as a diverted destination.
        val cdgResp = mapper.readTree(get("/api/v1/flights/timeline?airport=cdg").body())
        assertEquals(1L, cdgResp["totalCount"].asLong())
        assertEquals(nycBoundaryId.toString(), cdgResp["items"][0]["id"].asString())
        val fmnResp = mapper.readTree(get("/api/v1/flights/timeline?airport=fmn").body())
        assertEquals(1L, fmnResp["totalCount"].asLong())
        assertEquals(tieLowId.toString(), fmnResp["items"][0]["id"].asString())

        // 4. Airline + status filter
        val loCompleted = mapper.readTree(get("/api/v1/flights/timeline?airline=lo&status=COMPLETED").body())
        assertEquals(1L, loCompleted["totalCount"].asLong())
        assertEquals(nycBoundaryId.toString(), loCompleted["items"][0]["id"].asString())
        assertEquals("CSV_IMPORT", loCompleted["items"][0]["provenance"]["scheduleSource"].asString())
        assertEquals("MANUAL_USER", loCompleted["items"][0]["provenance"]["actualDepartureSource"].asString())
    }

    private fun airportId(iata: String): UUID = airportCatalog.findByIataCode(iata)!!.geoEntityId

    private fun insertFlight(
        activityId: UUID,
        userId: UUID,
        flightNumber: String,
        marketingCarrier: String,
        operatingCarrier: String,
        originId: UUID,
        destinationId: UUID,
        actualDestinationId: UUID?,
        status: String,
        providerCode: String,
        depLocal: LocalDateTime,
        depZone: String,
        depOffset: String,
        depUtc: Instant,
        arrLocal: LocalDateTime,
        arrZone: String,
        arrOffset: String,
        arrUtc: Instant,
        createdAt: Instant,
        actualDepSource: String? = null,
        actualDestSource: String? = null
    ) {
        val genericStatus = when (status) {
            "COMPLETED", "DIVERTED" -> "COMPLETED"
            "CANCELLED" -> "CANCELLED"
            else -> "PLANNED"
        }
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at, created_at)
               VALUES (?, ?, 'FLIGHT', ?, ?, ?, ?)""".trimIndent(),
            activityId, userId, genericStatus, Timestamp.from(depUtc), Timestamp.from(arrUtc), Timestamp.from(createdAt)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                 actual_destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                 flight_status, actual_departure_source, actual_destination_source)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            activityId, userId, providerCode, "cand-$activityId", flightNumber,
            marketingCarrier, operatingCarrier, originId, destinationId, actualDestinationId,
            depLocal, depZone, depOffset, Timestamp.from(depUtc),
            arrLocal, arrZone, arrOffset, Timestamp.from(arrUtc),
            status, actualDepSource, actualDestSource
        )
    }

    private fun get(path: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).GET().build(),
        HttpResponse.BodyHandlers.ofString()
    )

    companion object {
        @field:Container
        @JvmField
        val postgis: PostgreSQLContainer = PostgreSQLContainer(
            DockerImageName.parse("postgis/postgis:18-3.7").asCompatibleSubstituteFor("postgres")
        ).withDatabaseName("tripventory_test")
            .withUsername("tripventory")
            .withPassword("tripventory-test")

        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url", postgis::getJdbcUrl)
            registry.add("spring.datasource.username", postgis::getUsername)
            registry.add("spring.datasource.password", postgis::getPassword)
        }
    }
}
