package io.tripventory.aviation

import io.tripventory.backend.TripventoryApplication
import io.tripventory.geography.application.AirportCatalog
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.AfterEach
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
class LostToTimeIntegrationTest {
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

    @AfterEach
    fun reopen() {
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'ACTIVE' WHERE id IN (?, ?)", airportId("FRA"), airportId("CDG"))
        jdbc.update("UPDATE airport_detail SET vaulted_historic_tier = NULL, vaulted_source = NULL, operational_to = NULL WHERE geo_entity_id IN (?, ?)", airportId("FRA"), airportId("CDG"))
    }

    private fun close(airport: UUID, closedOn: String?, vaulted: Boolean = true) {
        jdbc.update("UPDATE geo_entity SET lifecycle_status = 'CLOSED' WHERE id = ?", airport)
        if (vaulted) jdbc.update("UPDATE airport_detail SET vaulted_historic_tier = 'MYTHIC', vaulted_source = 'test citation', operational_to = ?::date WHERE geo_entity_id = ?", closedOn, airport)
    }

    private fun at(text: String) = Instant.parse(text)

    @Test
    fun `lists only own pre closure contacts at a closed vaulted airport`() {
        val krk = airportId("KRK"); val fra = airportId("FRA"); val cdg = airportId("CDG")
        close(fra, "1998-07-06")
        val early = flight(localUserId, krk, fra, "COMPLETED", depAt = at("1997-05-01T08:00:00Z"))               // landing contact
        val back = flight(localUserId, fra, krk, "COMPLETED", depAt = at("1997-05-09T08:00:00Z"))                // departure contact
        val eve = flight(localUserId, krk, fra, "COMPLETED", depAt = at("1998-07-05T08:00:00Z"))                 // cutoff minus one day
        flight(localUserId, krk, fra, "COMPLETED", depAt = at("1998-07-06T08:00:00Z"))                           // closure day itself
        flight(localUserId, krk, fra, "COMPLETED", depAt = at("1998-07-05T23:00:00Z"), arrAt = at("1998-07-06T01:00:00Z")) // landing crosses the cutoff
        flight(localUserId, krk, fra, "COMPLETED", depAt = at("2024-05-01T08:00:00Z"))                           // modern flight
        flight(localUserId, krk, cdg, "COMPLETED", depAt = at("1997-06-01T08:00:00Z"))                           // ground/other airport, never closed
        flight(localUserId, krk, fra, "PLANNED", depAt = at("1997-06-02T08:00:00Z"))
        flight(localUserId, krk, fra, "CANCELLED", depAt = at("1997-06-03T08:00:00Z"))
        flight(otherUserId, krk, fra, "COMPLETED", depAt = at("1997-06-04T08:00:00Z"))                           // another account never leaks in
        val diverted = flight(localUserId, krk, cdg, "DIVERTED", actual = fra, depAt = at("1997-06-05T08:00:00Z"))
        val actualArrival = LocalDateTime.of(1997, 6, 5, 11, 0)
        jdbc.update("UPDATE flight_activity SET actual_arrival_local = ? WHERE activity_id = ?", actualArrival, diverted)
        flight(localUserId, krk, cdg, "DIVERTED", actual = fra, depAt = at("1997-06-08T08:00:00Z")) // no actual local arrival day
        flight(localUserId, krk, fra, "DIVERTED", actual = cdg, depAt = at("1997-06-06T08:00:00Z"))              // scheduled airport, not landed
        flight(localUserId, krk, fra, "DIVERTED", depAt = at("1997-06-07T08:00:00Z"))                            // no recorded landing: no contact

        assertEquals(
            setOf(early to "ARRIVAL", back to "DEPARTURE", eve to "ARRIVAL", diverted to "ARRIVAL"),
            contacts().toSet()
        )
        val first = mapper.readTree(get("/api/v1/airports/lost-to-time").body())["items"][0]
        assertEquals("1998-07-05", first["localDate"].asString()); assertEquals("1998-07-06", first["closedOn"].asString())
        assertEquals("test citation", first["closureSource"].asString())
    }

    @Test
    fun `local browser fixture survives startup reconciliation and a real manual flight reaches the shelf`() {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/manual"))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(
                """{"clientMutationId":"${UUID.randomUUID()}","flight":{"flightNumber":"TV347",
                    "originIata":"KRK","destinationIata":"X0Z","departure":{"localDateTime":"1998-07-04T08:00"},
                    "arrival":{"localDateTime":"1998-07-04T09:40"},"status":"COMPLETED","timePrecision":"EXACT_INSTANT"}}"""
            ))
            .build()
        val saved = client.send(request, HttpResponse.BodyHandlers.ofString())
        assertEquals(201, saved.statusCode(), saved.body())
        val response = get("/api/v1/airports/lost-to-time")
        assertEquals(200, response.statusCode(), response.body())
        val item = mapper.readTree(response.body())["items"]?.singleOrNull()
        assertTrue(item != null, "The saved flight must reach Lost to Time after a normal startup")
        val contact = requireNotNull(item)
        assertEquals("TV347", contact["flightNumber"].asString())
        assertEquals("X0Z", contact["iataCode"].asString())
        assertEquals("ARRIVAL", contact["contact"].asString())
        assertEquals("LOCAL_FIXTURE", contact["closureSource"].asString())
    }

    @Test
    fun `deleting and restoring the last contact removes and restores the shelf entry and missing closure date never counts`() {
        val krk = airportId("KRK"); val fra = airportId("FRA"); val cdg = airportId("CDG")
        close(fra, "1998-07-06"); close(cdg, null, vaulted = false)
        val only = flight(localUserId, krk, fra, "COMPLETED", depAt = at("1997-05-01T08:00:00Z"))
        flight(localUserId, krk, cdg, "COMPLETED", depAt = at("1997-05-02T08:00:00Z")) // CLOSED but no vault row/closure date
        assertEquals(1, contacts().size)
        jdbc.update("UPDATE activity SET deleted_at = now(), status = 'SOFT_DELETED' WHERE id = ?", only)
        assertEquals(0, contacts().size)
        jdbc.update("UPDATE activity SET deleted_at = NULL, status = 'COMPLETED' WHERE id = ?", only)
        assertEquals(1, contacts().size)
    }

    private fun contacts(): List<Pair<UUID, String>> {
        val response = get("/api/v1/airports/lost-to-time")
        assertEquals(200, response.statusCode(), response.body())
        val payload = mapper.readTree(response.body())
        assertTrue(payload.isObject, "Expected a shelf response object")
        // The serialized default empty list can be omitted from the wire response.
        val items = payload["items"] ?: return emptyList()
        assertTrue(items.isArray, "Expected an array of contacts")
        return items.toList().map { UUID.fromString(it["flightId"].asString()) to it["contact"].asString() }
    }

    private fun airportId(iata: String): UUID = airportCatalog.findByIataCode(iata)!!.geoEntityId

    private fun flight(userId: UUID, origin: UUID, dest: UUID, status: String, actual: UUID? = null, depAt: Instant? = null, arrAt: Instant? = null): UUID {
        val id = UUID.randomUUID()
        val dep = depAt ?: Instant.parse("2024-01-01T08:00:00Z").plusSeconds(86_400 * ++day)
        val arr = arrAt ?: dep.plusSeconds(7_200)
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
