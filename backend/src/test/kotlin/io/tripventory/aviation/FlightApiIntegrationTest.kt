package io.tripventory.aviation

import io.tripventory.backend.TripventoryApplication
import io.tripventory.aviation.application.FlightExtrasService
import io.tripventory.common.NotFoundException

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import io.tripventory.geography.application.AirportCatalog
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.shared.domain.TravelMode
import io.tripventory.geography.imports.GeoNamesImportService
import io.tripventory.identity.infrastructure.jdbc.OidcIdentityRepository
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import io.tripventory.testing.SharedPostgisContainer
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.sql.Timestamp
import java.time.Duration
import java.time.Instant
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class FlightApiIntegrationTest {
    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var airportCatalog: AirportCatalog

    @Autowired
    private lateinit var geoNamesImportService: GeoNamesImportService

    @Autowired
    private lateinit var oidcIdentities: OidcIdentityRepository

    @Autowired
    private lateinit var roadTripService: io.tripventory.roadtrips.application.RoadTripService

    @Autowired
    private lateinit var countryCatalogService: CountryCatalogService

    @Autowired
    private lateinit var flightExtras: FlightExtrasService

    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build()
    private val demoUser = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val otherUser = UUID.fromString("22222222-2222-4222-8222-222222222222")

    @BeforeEach
    fun cleanUserTimeline() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
        cleanOtherUserTimeline()
    }

    @AfterEach
    fun cleanAfterTest() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
        cleanOtherUserTimeline()
    }

    private fun cleanOtherUserTimeline() {
        jdbc.update("DELETE FROM activity_relation WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM flight_change_audit WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM sync_mutation WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM csv_import_batch WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM road_trip_entry WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM visit_episode WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM flight_activity WHERE user_id = ?", otherUser)
        jdbc.update("DELETE FROM activity WHERE user_id = ?", otherUser)
    }

    @Test
    fun `OIDC identity is stable for issuer subject and does not use email as identity`() {
        val subject = "integration-subject-${UUID.randomUUID()}"
        val issuerA = "https://issuer-a.example.test/"
        val issuerB = "https://issuer-b.example.test/"
        val first = oidcIdentities.resolveOrCreate(issuerA, subject)
        val repeat = oidcIdentities.resolveOrCreate(issuerA, subject)
        val otherIssuer = oidcIdentities.resolveOrCreate(issuerB, subject)
        assertEquals(first, repeat)
        assertTrue(first != otherIssuer, "The same subject at a different issuer is a different external identity")
        jdbc.update("DELETE FROM oidc_identity WHERE issuer IN (?, ?)", issuerA, issuerB)
        jdbc.update("DELETE FROM app_user WHERE id IN (?, ?)", first, otherIssuer)
    }

    @Test
    fun `browser JSON POST preflight allows only the configured local Compose web origin`() {
        val allowedRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/search"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "http://127.0.0.1:8080")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val allowedResponse = client.send(allowedRequest, HttpResponse.BodyHandlers.ofString())
        assertEquals(200, allowedResponse.statusCode())
        assertEquals("http://127.0.0.1:8080", allowedResponse.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertTrue(allowedResponse.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("POST"))

        val rejectedRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/search"))
            .timeout(Duration.ofSeconds(5))
            .header("Origin", "https://untrusted.example")
            .header("Access-Control-Request-Method", "POST")
            .header("Access-Control-Request-Headers", "content-type")
            .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
            .build()
        val rejectedResponse = client.send(rejectedRequest, HttpResponse.BodyHandlers.ofString())
        assertNull(rejectedResponse.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test
    fun `airport snapshot lists IATA airports with a version ETag and answers 304 when unchanged`() {
        val mapper = tools.jackson.databind.ObjectMapper()
        val first = get("/api/v1/airports/snapshot")
        assertEquals(200, first.statusCode(), first.body())
        val etag = first.headers().firstValue("ETag").orElseThrow()
        val json = mapper.readTree(first.body())
        assertEquals("\"${json["version"].asString()}\"", etag)
        val entries = (0 until json["airports"].size()).map { json["airports"][it] }
        val codes = entries.map { it["iataCode"].asString() }
        assertTrue(codes.containsAll(listOf("KRK", "FRA", "CDG")), "seeded airports must be present: $codes")
        assertEquals(codes.sorted(), codes, "airports are ordered by IATA code")
        val krk = entries.first { it["iataCode"].asString() == "KRK" }
        assertEquals("Europe/Warsaw", krk["timeZoneId"].asString())
        assertTrue(krk["geoEntityId"].asString().isNotBlank())

        fun conditional(value: String) = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/airports/snapshot"))
                .header("If-None-Match", value).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        val unchanged = conditional(etag)
        assertEquals(304, unchanged.statusCode())
        assertTrue(unchanged.body().isEmpty())
        assertEquals(304, conditional("W/$etag").statusCode())
        assertEquals(200, conditional("\"stale\"").statusCode())

        val timeZoneBefore = jdbc.queryForObject("SELECT timezone_id FROM airport_detail WHERE current_iata_code = 'KRK'", String::class.java)
        try {
            jdbc.update("UPDATE airport_detail SET timezone_id = 'Europe/Berlin' WHERE current_iata_code = 'KRK'")
            val changed = conditional(etag)
            assertEquals(200, changed.statusCode(), "a changed airport must invalidate the old version")
            assertNotEquals(etag, changed.headers().firstValue("ETag").orElseThrow())
        } finally {
            jdbc.update("UPDATE airport_detail SET timezone_id = ? WHERE current_iata_code = 'KRK'", timeZoneBefore)
        }
    }

    @Test
    fun `browser GET preflight for the airport snapshot allows If-None-Match from the configured origin only`() {
        fun preflight(origin: String) = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/airports/snapshot"))
                .timeout(Duration.ofSeconds(5))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "if-none-match,authorization")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        val allowed = preflight("http://127.0.0.1:8080")
        assertEquals(200, allowed.statusCode())
        assertEquals("http://127.0.0.1:8080", allowed.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("If-None-Match", ignoreCase = true))
        assertNull(preflight("https://untrusted.example").headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test
    fun `browser GET preflight for flight detail allows the configured origin and Authorization header only`() {
        fun preflight(origin: String) = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/${UUID.randomUUID()}"))
                .timeout(Duration.ofSeconds(5))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "GET")
                .header("Access-Control-Request-Headers", "authorization")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )

        val allowed = preflight("http://127.0.0.1:8080")
        assertEquals(200, allowed.statusCode())
        assertEquals("http://127.0.0.1:8080", allowed.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Methods").orElse("").contains("GET"))
        assertTrue(allowed.headers().firstValue("Access-Control-Allow-Headers").orElse("").contains("Authorization", ignoreCase = true))

        assertNull(preflight("https://untrusted.example").headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test
    fun `request correlation IDs are returned and invalid client values are replaced`() {
        val suppliedId = UUID.randomUUID().toString()
        val validRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights"))
            .header("X-Request-Id", suppliedId)
            .GET().build()
        val valid = client.send(validRequest, HttpResponse.BodyHandlers.ofString())
        assertEquals(suppliedId, valid.headers().firstValue("X-Request-Id").orElse(null))

        val invalidRequest = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights"))
            .header("X-Request-Id", "customer-email-and-arbitrary-text")
            .GET().build()
        val invalid = client.send(invalidRequest, HttpResponse.BodyHandlers.ofString())
        val generated = invalid.headers().firstValue("X-Request-Id").orElse("")
        assertTrue(runCatching { UUID.fromString(generated) }.isSuccess)
    }

    @Test
    fun `airport lookup uses canonical airport catalogue`() {
        val response = get("/api/v1/airports?query=KRK")
        assertEquals(200, response.statusCode())
        assertTrue(response.body().contains("KRK"))
        assertTrue(response.body().contains("Kraków John Paul II International Airport"))
    }

    @Test
    fun `airport autocomplete matches the city name as well as airport name and code`() {
        val response = get("/api/v1/airports?query=Frankfurt")
        assertEquals(200, response.statusCode())
        assertTrue(response.body().contains("FRA"))
        assertTrue(response.body().contains("Frankfurt Airport"))
    }

    @Test
    fun `complete API flow searches and selects a planned flight`() {
        val candidates = searchDemoFlight()
        assertEquals(200, candidates.statusCode())
        assertTrue(candidates.body().contains("TV1001"))
        assertTrue(candidates.body().contains("SYNTHETIC_DEMO_FIXTURE_NOT_REAL_SCHEDULE_DATA"))

        val selected = selectDemoFlight()
        assertEquals(201, selected.statusCode())
        assertTrue(selected.body().contains("\"status\":\"PLANNED\""))
        assertTrue(selected.body().contains("TV1001"))

        val history = get("/api/v1/flights")
        assertEquals(200, history.statusCode())
        assertTrue(history.body().contains("TV1001"))
    }

    @Test
    fun `selecting the same provider candidate is idempotent`() {
        searchDemoFlight()
        val first = selectDemoFlight()
        val second = selectDemoFlight()
        assertEquals(201, first.statusCode())
        assertEquals(201, second.statusCode())
        val firstId = Regex("\\\"id\\\":\\\"([^\\\"]+)\\\"").find(first.body())?.groupValues?.get(1)
        val secondId = Regex("\\\"id\\\":\\\"([^\\\"]+)\\\"").find(second.body())?.groupValues?.get(1)
        assertEquals(firstId, secondId)
        val count = jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, demoUser)
        assertEquals(1, count)
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `concurrent duplicate selections create exactly one activity`() {
        searchDemoFlight()
        val first = CompletableFuture.supplyAsync { selectDemoFlight() }
        val second = CompletableFuture.supplyAsync { selectDemoFlight() }
        val firstResponse = first.get(15, TimeUnit.SECONDS)
        val secondResponse = second.get(15, TimeUnit.SECONDS)

        assertEquals(201, firstResponse.statusCode())
        assertEquals(201, secondResponse.statusCode())
        val firstId = Regex("\\\"id\\\":\\\"([^\\\"]+)\\\"").find(firstResponse.body())?.groupValues?.get(1)
        val secondId = Regex("\\\"id\\\":\\\"([^\\\"]+)\\\"").find(secondResponse.body())?.groupValues?.get(1)
        assertEquals(firstId, secondId)
        val count = jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, demoUser)
        assertEquals(1, count)
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `concurrent overlapping flight candidates cannot both be added to one timeline`() {
        val candidates = searchDemoFlight()
        assertEquals(200, candidates.statusCode())
        assertTrue(candidates.body().contains("TV1001"))
        assertTrue(candidates.body().contains("TV1004"))

        val first = CompletableFuture.supplyAsync {
            post("/api/v1/flights", """{"providerCode":"DEMO_FIXTURE","candidateId":"demo:TV1001:2027-06-15"}""")
        }
        val second = CompletableFuture.supplyAsync {
            post("/api/v1/flights", """{"providerCode":"DEMO_FIXTURE","candidateId":"demo:TV1004:2027-06-15"}""")
        }
        val responses = listOf(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))

        assertEquals(listOf(201, 409), responses.map { it.statusCode() }.sorted())
        val count = jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, demoUser)
        assertEquals(1, count)
    }

    private fun manualFlightBody(
        requestId: UUID = UUID.randomUUID(),
        number: String = "LO3912",
        departure: String = "2026-06-10T06:30",
        arrival: String = "2026-06-10T08:05",
        status: String = "COMPLETED"
    ) = """{"clientMutationId":"$requestId","flight":{"flightNumber":"$number","originIata":"KRK","destinationIata":"FRA",
        "departure":{"localDateTime":"$departure"},"arrival":{"localDateTime":"$arrival"},"status":"$status"}}"""

    private fun activityCount() = jdbc.queryForObject("SELECT count(*) FROM activity WHERE user_id = ?", Int::class.java, demoUser)

    @Test
    fun `manual flight is created once, replays idempotently and rejects a different payload under the same id`() {
        val requestId = UUID.randomUUID()
        val created = post("/api/v1/flights/manual", manualFlightBody(requestId))
        assertEquals(201, created.statusCode(), created.body())
        val json = tools.jackson.databind.ObjectMapper().readTree(created.body())
        assertEquals("COMPLETED", json["status"].asString())
        assertEquals("LO3912", json["flight"]["flightNumber"].asString())
        assertEquals("MANUAL_ENTRY", json["flight"]["dataQualityLabel"].asString())
        assertEquals("KRK", json["flight"]["originIata"].asString())

        val replay = post("/api/v1/flights/manual", manualFlightBody(requestId))
        assertEquals(200, replay.statusCode(), replay.body())
        assertEquals(json["id"].asString(), tools.jackson.databind.ObjectMapper().readTree(replay.body())["id"].asString())
        assertEquals(1, activityCount())

        val different = post("/api/v1/flights/manual", manualFlightBody(requestId, number = "LO3000"))
        assertEquals(409, different.statusCode())
        assertEquals(1, activityCount())
        val persisted = jdbc.queryForMap("SELECT flight_status, provider_code FROM flight_activity WHERE user_id = ?", demoUser)
        assertEquals("COMPLETED", persisted["flight_status"])
        assertEquals("MANUAL", persisted["provider_code"])
    }

    @Test
    fun `booking read distinguishes no code from a foreign missing or deleted flight`() {
        val json = tools.jackson.databind.ObjectMapper()
        val created = post("/api/v1/flights/manual", manualFlightBody(UUID.randomUUID()))
        assertEquals(201, created.statusCode(), created.body())
        val flightId = UUID.fromString(json.readTree(created.body())["id"].asString())
        val path = "/api/v1/flights/$flightId/booking"

        val empty = get(path)
        assertEquals(200, empty.statusCode())
        val emptyCode = json.readTree(empty.body())["bookingCode"]
        assertTrue(emptyCode == null || emptyCode.isNull)
        assertEquals(200, put(path, """{"bookingCode":"ABC123"}""").statusCode())
        val booking = get(path)
        assertEquals(200, booking.statusCode())
        assertEquals("ABC123", json.readTree(booking.body())["bookingCode"].asString())
        assertThrows(NotFoundException::class.java) { flightExtras.bookingCode(otherUser, flightId) }
        assertEquals(404, get("/api/v1/flights/${UUID.randomUUID()}/booking").statusCode())

        flightExtras.remove(demoUser, flightId)
        assertEquals(404, get(path).statusCode())
    }

    @Test
    fun `manual flight validation errors are client errors and nothing is stored`() {
        assertEquals(400, post("/api/v1/flights/manual", manualFlightBody(status = "CANCELLED")).statusCode())
        assertEquals(400, post("/api/v1/flights/manual", manualFlightBody(arrival = "2026-06-10T05:00")).statusCode())
        assertEquals(400, post("/api/v1/flights/manual", manualFlightBody(departure = "2099-06-10T06:30", arrival = "2099-06-10T08:05")).statusCode())
        assertEquals(400, post("/api/v1/flights/manual", manualFlightBody(number = "!!")).statusCode())
        assertEquals(0, activityCount())
    }

    @Test
    fun `manual flight overlapping an existing activity is a conflict that is never shifted`() {
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', ?, ?)""".trimIndent(),
            UUID.randomUUID(), demoUser, Timestamp.from(Instant.parse("2026-06-10T04:00:00Z")), Timestamp.from(Instant.parse("2026-06-10T07:00:00Z"))
        )

        val response = post("/api/v1/flights/manual", manualFlightBody())

        assertEquals(409, response.statusCode())
        assertEquals(1, activityCount())
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `two different overlapping manual flights sent concurrently cannot both be stored`() {
        val first = CompletableFuture.supplyAsync { post("/api/v1/flights/manual", manualFlightBody(number = "LO3912")) }
        val second = CompletableFuture.supplyAsync {
            post("/api/v1/flights/manual", manualFlightBody(number = "LH1363", departure = "2026-06-10T07:00", arrival = "2026-06-10T08:30"))
        }
        val responses = listOf(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))

        assertEquals(listOf(201, 409), responses.map { it.statusCode() }.sorted())
        assertEquals(1, activityCount())
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `the same manual flight sent concurrently creates exactly one activity`() {
        val body = manualFlightBody()
        val first = CompletableFuture.supplyAsync { post("/api/v1/flights/manual", body) }
        val second = CompletableFuture.supplyAsync { post("/api/v1/flights/manual", body) }
        val responses = listOf(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))

        assertEquals(listOf(200, 201), responses.map { it.statusCode() }.sorted())
        assertEquals(1, activityCount())
    }

    @Test
    fun `offline sync mutation creates a manual flight idempotently`() {
        val mutationId = UUID.randomUUID()
        val body = """{"clientMutationId":"$mutationId","mutationType":"FLIGHT_MANUAL_CREATE","manualFlight":{
            "flightNumber":"LO3912","originIata":"KRK","destinationIata":"FRA",
            "departure":{"localDateTime":"2026-06-10T06:30"},"arrival":{"localDateTime":"2026-06-10T08:05"},"status":"COMPLETED"}}"""

        val first = post("/api/v1/sync/mutations", body)
        val retry = post("/api/v1/sync/mutations", body)

        assertEquals(200, first.statusCode(), first.body())
        assertEquals(200, retry.statusCode())
        assertEquals(first.body(), retry.body())
        assertEquals("true", first.headers().firstValue("X-Tripventory-New-Actual-Flight").orElse(null))
        assertTrue(retry.headers().firstValue("X-Tripventory-New-Actual-Flight").isEmpty)
        assertTrue(first.body().contains("COMPLETED"))
        assertEquals(1, activityCount())
    }

    @Test
    fun `browser preflight for manual flight creation allows only the configured origin`() {
        fun preflight(origin: String) = client.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/v1/flights/manual"))
                .timeout(Duration.ofSeconds(5))
                .header("Origin", origin)
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "authorization,content-type")
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString()
        )
        val allowed = preflight("http://127.0.0.1:8080")
        assertEquals(200, allowed.statusCode())
        assertEquals("http://127.0.0.1:8080", allowed.headers().firstValue("Access-Control-Allow-Origin").orElse(null))
        assertNull(preflight("https://untrusted.example").headers().firstValue("Access-Control-Allow-Origin").orElse(null))
    }

    @Test
    fun `unexplained overlapping car activity blocks flight selection`() {
        searchDemoFlight()
        val flightStart = Instant.parse("2027-06-15T04:30:00Z")
        val flightEnd = Instant.parse("2027-06-15T06:05:00Z")
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', ?, ?)""".trimIndent(),
            UUID.randomUUID(), demoUser, Timestamp.from(flightStart), Timestamp.from(flightEnd)
        )
        val response = selectDemoFlight()
        assertEquals(409, response.statusCode())
        assertTrue(response.body().contains("overlaps another activity"))
    }

    @Test
    fun `invalid calendar date is rejected before provider lookup`() {
        val response = post(
            "/api/v1/flights/search",
            """{"originIata":"KRK","destinationIata":"FRA","departureDate":"2027-02-29"}"""
        )
        assertEquals(400, response.statusCode())
    }

    @Test
    fun `unknown airport is reported as not found`() {
        val response = post(
            "/api/v1/flights/search",
            """{"originIata":"ZZZ","destinationIata":"FRA","departureDate":"2027-06-15"}"""
        )
        assertEquals(404, response.statusCode())
    }


    @Test
    fun `historical airport without current IATA remains in catalogue but is not a flight endpoint option`() {
        val entityId = UUID.randomUUID()
        val airportName = "Historic Airfield ${entityId.toString().take(8)}"
        try {
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', ?, 'HISTORICAL')",
                entityId, airportName
            )
            jdbc.update(
                "INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code) VALUES (?, NULL, NULL)",
                entityId
            )

            val catalogueAirport = airportCatalog.search(airportName, 5).single()
            assertEquals(entityId, catalogueAirport.geoEntityId)
            assertNull(catalogueAirport.iataCode)

            val flightEndpointOptions = get("/api/v1/airports?query=${java.net.URLEncoder.encode(airportName, Charsets.UTF_8)}")
            assertEquals(200, flightEndpointOptions.statusCode())
            assertEquals("[]", flightEndpointOptions.body())
        } finally {
            jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id = ?", entityId)
            jdbc.update("DELETE FROM geo_entity WHERE id = ?", entityId)
        }
    }

    @Test
    fun `test database is real PostGIS rather than an H2 substitute`() {
        val version = jdbc.queryForObject("SELECT PostGIS_Full_Version()", String::class.java)
        assertTrue(version != null && version.contains("POSTGIS"))
    }

    @Test
    fun `overlapping activity owned by another user does not block this user's flight`() {
        searchDemoFlight()
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               VALUES (?, ?, 'CAR_TRIP', 'COMPLETED', ?, ?)""".trimIndent(),
            UUID.randomUUID(), otherUser,
            Timestamp.from(Instant.parse("2027-06-15T04:00:00Z")),
            Timestamp.from(Instant.parse("2027-06-15T07:00:00Z"))
        )

        val response = selectDemoFlight()

        assertEquals(201, response.statusCode())
    }

    @Test
    fun `same airport cannot be used as both flight endpoints`() {
        val response = post(
            "/api/v1/flights/search",
            """{"originIata":"KRK","destinationIata":"KRK","departureDate":"2027-06-15"}"""
        )
        assertEquals(400, response.statusCode())
    }

    @Test
    fun `unknown or expired candidate cannot be selected`() {
        val response = post(
            "/api/v1/flights",
            """{"providerCode":"DEMO_FIXTURE","candidateId":"demo:DOES_NOT_EXIST:2027-06-15"}"""
        )
        assertEquals(404, response.statusCode())
    }


    @Test
    fun `helicopter trip round trips through persistence without becoming a commercial flight`() {
        val response = post("/api/v1/road-trips/historical", """{
            "title":"Central Europe helicopter transfer",
            "travelMode":"HELICOPTER",
            "startsOn":"2025-08-01",
            "endsOn":"2025-08-04",
            "cityStops":[
              {"geoEntityId":"20000000-0000-4000-8000-000000000001","arrivalOn":"2025-08-01","departureOn":"2025-08-02"},
              {"geoEntityId":"20000000-0000-4000-8000-000000000002","arrivalOn":"2025-08-02","departureOn":"2025-08-03"},
              {"geoEntityId":"20000000-0000-4000-8000-000000000003","arrivalOn":"2025-08-03","departureOn":"2025-08-04"}
            ]
        }""")
        assertEquals(201, response.statusCode())
        assertTrue(response.body().contains("HISTORICAL_CITIES"))
        assertTrue(response.body().contains("\"travelMode\":\"HELICOPTER\""))
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(response.body())?.groupValues?.get(1)
            ?: error("Road trip ID missing")
        val saved = get("/api/v1/road-trips/$tripId")
        assertEquals(200, saved.statusCode())
        assertTrue(saved.body().contains("\"travelMode\":\"HELICOPTER\""))
        val activityType = jdbc.queryForObject("SELECT activity_type FROM activity WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", String::class.java, UUID.fromString(tripId))
        assertEquals("HELICOPTER_RIDE", activityType)
    }

    @Test
    fun `historical road trip preserves exactly the city order entered`() {
        val response = post("/api/v1/road-trips/historical", """{
            "title":"Central Europe ferry weekend",
            "travelMode":"FERRY",
            "startsOn":"2025-08-01",
            "endsOn":"2025-08-04",
            "cityStops":[
              {"geoEntityId":"20000000-0000-4000-8000-000000000001","arrivalOn":"2025-08-01","departureOn":"2025-08-02"},
              {"geoEntityId":"20000000-0000-4000-8000-000000000002","arrivalOn":"2025-08-02","departureOn":"2025-08-03"},
              {"geoEntityId":"20000000-0000-4000-8000-000000000003","arrivalOn":"2025-08-03","departureOn":"2025-08-04"}
            ]
        }""")
        assertEquals(201, response.statusCode())
        assertTrue(response.body().contains("HISTORICAL_CITIES"))
        assertTrue(response.body().contains("\"travelMode\":\"FERRY\""))
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(response.body())?.groupValues?.get(1)
            ?: error("Road trip ID missing")
        val saved = get("/api/v1/road-trips/$tripId")
        assertEquals(200, saved.statusCode())
        val krakow = saved.body().indexOf("Kraków")
        val frankfurt = saved.body().indexOf("Frankfurt")
        val paris = saved.body().indexOf("Paris")
        assertTrue(krakow >= 0 && krakow < frankfurt && frankfurt < paris, saved.body())
        assertTrue(saved.body().contains("2025-08-01"))
        assertTrue(saved.body().contains("\"countriesVisited\":[\"France\",\"Germany\",\"Poland\"]"), saved.body())
        val totalKm = Regex("\"distanceKm\":([0-9.]+)").find(saved.body())?.groupValues?.get(1)?.toDouble()
            ?: error("Straight-line estimate missing: ${saved.body()}")
        assertTrue(totalKm in 1250.0..1300.0, "Expected two straight-line legs totalling about 1,281 km, got $totalKm")
        assertTrue(saved.body().contains("\"distanceMethodology\":\"HAVERSINE_ESTIMATE\""), saved.body())
        val activityType = jdbc.queryForObject("SELECT activity_type FROM activity WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", String::class.java, UUID.fromString(tripId))
        assertEquals("FERRY_RIDE", activityType)
    }

    @Test
    fun `historical city trip estimates Haversine distance between canonical city coordinates`() {
        val krakow = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val frankfurt = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val response = post("/api/v1/road-trips/historical", """{
            "title":"Krakow to Frankfurt", "startsOn":"2025-08-01", "endsOn":"2025-08-02",
            "cityStops":[{"geoEntityId":"$krakow"},{"geoEntityId":"$frankfurt"}]
        }""")
        assertEquals(201, response.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(response.body())?.groupValues?.get(1)
            ?: error("Road trip ID missing")
        val saved = get("/api/v1/road-trips/$tripId")
        assertEquals(200, saved.statusCode())
        val km = Regex("\"distanceKm\":([0-9.]+)").find(saved.body())?.groupValues?.get(1)?.toDouble()
            ?: error("Haversine estimate missing: ${saved.body()}")
        assertTrue(km in 795.0..810.0, "Expected Kraków-Frankfurt great-circle distance near 803 km, got $km")
        assertTrue(saved.body().contains("\"distanceMethodology\":\"HAVERSINE_ESTIMATE\""), saved.body())
        val citySearch = get("/api/v1/places?query=Paris&type=CITY")
        assertTrue(citySearch.body().contains("\"countryName\":\"France\""), citySearch.body())
    }

    @Test
    fun `GeoNames import is streaming idempotent and keeps alternate names on one canonical place`() {
        val temp = Files.createTempDirectory("tripventory-geonames-test")
        val allCountries = temp.resolve("allCountries.zip")
        val alternateNames = temp.resolve("alternateNamesV2.zip")
        val countryInfo = temp.resolve("countryInfo.txt")
        val countryGeoId = 9_100_000_001L
        val cityGeoId = 9_100_000_002L
        val aliasGeoId = 9_100_000_003L
        val countryId = UUID.nameUUIDFromBytes("GEONAMES:$countryGeoId".toByteArray(StandardCharsets.UTF_8))
        val cityId = UUID.nameUUIDFromBytes("GEONAMES:$cityGeoId".toByteArray(StandardCharsets.UTF_8))
        val aliasId = UUID.nameUUIDFromBytes("GEONAMES:ALT:$aliasGeoId".toByteArray(StandardCharsets.UTF_8))

        val countryFields = MutableList(19) { "" }
        countryFields[0] = "XZ"
        countryFields[1] = "XZZ"
        countryFields[4] = "Testland"
        countryFields[16] = countryGeoId.toString()
        Files.writeString(countryInfo, countryFields.joinToString("\t"), StandardCharsets.UTF_8)

        val cityFields = MutableList(19) { "" }
        cityFields[0] = cityGeoId.toString()
        cityFields[1] = "Sampleville"
        cityFields[2] = "Sampleville"
        cityFields[4] = "50.0"
        cityFields[5] = "20.0"
        cityFields[6] = "P"
        cityFields[7] = "PPL"
        cityFields[8] = "XZ"
        cityFields[10] = "01"
        cityFields[14] = "1234"
        cityFields[17] = "Europe/Warsaw"
        cityFields[18] = "2026-01-01"
        writeZip(allCountries, "allCountries.txt", cityFields.joinToString("\t"))
        writeZip(
            alternateNames,
            "alternateNamesV2.txt",
            listOf(
                listOf(aliasGeoId, cityGeoId, "pl", "Miasteczko Testowe", "1", "0", "0", "0", "", "").joinToString("\t"),
                listOf(aliasGeoId + 1, 999_999_999L, "pl", "Pominięte", "1", "0", "0", "0", "", "").joinToString("\t"),
            ).joinToString("\n")
        )

        try {
            val first = geoNamesImportService.importFiles(allCountries, alternateNames, countryInfo)
            assertEquals(1, first.countriesImported)
            assertEquals(1, first.populatedPlacesImported)
            assertEquals(1, first.languageNamesProcessed)

            val alias = jdbc.query(
                "SELECT geo_entity_id, name, language_tag, is_preferred_name FROM geo_entity_name WHERE id = ?",
                { rs, _ -> listOf(rs.getObject(1, UUID::class.java), rs.getString(2), rs.getString(3), rs.getBoolean(4)) }, aliasId
            ).single()
            assertEquals(cityId, alias[0])
            assertEquals("Miasteczko Testowe", alias[1])
            assertEquals("pl", alias[2])
            assertEquals(true, alias[3])
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM geo_entity_relationship WHERE parent_geo_entity_id = ? AND child_geo_entity_id = ? AND relationship_type = 'CONTAINS' AND source_code = 'GEONAMES'",
                Long::class.java, countryId, cityId
            ))
            assertEquals(50.0, jdbc.queryForObject(
                "SELECT ST_Y(geom) FROM geo_entity_geometry WHERE geo_entity_id = ? AND source_code = 'GEONAMES'",
                Double::class.java, cityId
            )!!, 0.000001)

            geoNamesImportService.importFiles(allCountries, alternateNames, countryInfo)
            assertEquals(1L, jdbc.queryForObject(
                "SELECT COUNT(*) FROM geo_entity_name WHERE source_code = 'GEONAMES_ALT' AND source_external_id = ?",
                Long::class.java, aliasGeoId.toString()
            ))
        } finally {
            jdbc.update("DELETE FROM geo_entity_relationship WHERE parent_geo_entity_id = ? OR child_geo_entity_id = ?", countryId, cityId)
            jdbc.update("DELETE FROM geo_entity_name WHERE geo_entity_id IN (?, ?)", countryId, cityId)
            jdbc.update("DELETE FROM geo_entity_geometry WHERE geo_entity_id = ?", cityId)
            jdbc.update("DELETE FROM geo_entity_external_id WHERE source_code = 'GEONAMES' AND external_id IN (?, ?)", countryGeoId.toString(), cityGeoId.toString())
            jdbc.update("DELETE FROM city_detail WHERE geo_entity_id = ?", cityId)
            jdbc.update("DELETE FROM territorial_unit_detail WHERE geo_entity_id = ?", countryId)
            jdbc.update("DELETE FROM geo_entity WHERE id IN (?, ?)", cityId, countryId)
            Files.deleteIfExists(allCountries)
            Files.deleteIfExists(alternateNames)
            Files.deleteIfExists(countryInfo)
            Files.deleteIfExists(temp)
        }
    }

    private fun writeZip(path: java.nio.file.Path, entryName: String, line: String) {
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry(entryName))
            zip.write(line.toByteArray(StandardCharsets.UTF_8))
            zip.closeEntry()
        }
    }

    @Test
    fun `place search returns localized aliases and keeps searching independent from display locale`() {
        val cityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val countryId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        val aliasIds = listOf(
            UUID.nameUUIDFromBytes("TEST_I18N:CRACOVIA".toByteArray()),
            UUID.nameUUIDFromBytes("TEST_I18N:POLONIA".toByteArray())
        )
        jdbc.update(
            "INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name) VALUES (?, ?, 'Cracovia', 'es', 'LOCAL', 'TEST_I18N', TRUE)",
            aliasIds[0], cityId
        )
        jdbc.update(
            "INSERT INTO geo_entity_name(id, geo_entity_id, name, language_tag, name_type, source_code, is_preferred_name) VALUES (?, ?, 'Polonia', 'es', 'LOCAL', 'TEST_I18N', TRUE)",
            aliasIds[1], countryId
        )
        try {
            val response = get("/api/v1/places?query=Cracovia&type=CITY", "es-ES, en;q=0.8")
            assertEquals(200, response.statusCode())
            assertTrue(response.body().contains("\"name\":\"Cracovia\""), response.body())
            assertTrue(response.body().contains("\"countryName\":\"Polonia\""), response.body())
        } finally {
            jdbc.update("DELETE FROM geo_entity_name WHERE id IN (?, ?)", aliasIds[0], aliasIds[1])
        }
    }

    @Test
    fun `GPS recording is idempotent and only becomes a completed activity when stopped`() {
        val started = post("/api/v1/road-trips/recordings", """{"title":"Weekend cycle", "travelMode":"BICYCLE"}""")
        assertEquals(201, started.statusCode())
        assertTrue(started.body().contains("\"status\":\"RECORDING\""))
        assertTrue(started.body().contains("\"travelMode\":\"BICYCLE\""))
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(started.body())?.groupValues?.get(1)
            ?: error("Recording ID missing")
        val now = Instant.now().minusSeconds(2)
        val sample1 = UUID.randomUUID()
        val sample2 = UUID.randomUUID()
        val points = """{"points":[
          {"clientSampleId":"$sample1","sequenceNo":0,"recordedAt":"$now","latitude":50.0614,"longitude":19.9366,"accuracyMeters":8.0},
          {"clientSampleId":"$sample2","sequenceNo":1,"recordedAt":"${now.plusSeconds(1)}","latitude":50.0647,"longitude":19.9450,"accuracyMeters":7.0}
        ]}"""
        val firstAppend = post("/api/v1/road-trips/$tripId/points", points)
        assertEquals(200, firstAppend.statusCode())
        assertTrue(firstAppend.body().contains("\"accepted\":2"))
        val retry = post("/api/v1/road-trips/$tripId/points", points)
        assertEquals(200, retry.statusCode(), retry.body())
        assertTrue(retry.body().contains("\"accepted\":0"))
        assertTrue(retry.body().contains("\"alreadyStored\":2"))
        val stopped = post("/api/v1/road-trips/$tripId/stop", "{}")
        assertEquals(200, stopped.statusCode())
        assertTrue(stopped.body().contains("\"status\":\"COMPLETED\""))
        assertTrue(stopped.body().contains("\"trackPointCount\":2"))
        val activityStatus = jdbc.queryForObject("SELECT status FROM activity WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", String::class.java, UUID.fromString(tripId))
        assertEquals("COMPLETED", activityStatus)
        val activityType = jdbc.queryForObject("SELECT activity_type FROM activity WHERE id = (SELECT activity_id FROM road_trip_entry WHERE id = ?)", String::class.java, UUID.fromString(tripId))
        assertEquals("CYCLING", activityType)
    }

    @Test
    fun `empty GPS recording cannot be marked completed`() {
        val started = post("/api/v1/road-trips/recordings", """{"title":"No-fix recording"}""")
        assertEquals(201, started.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(started.body())?.groupValues?.get(1)
            ?: error("Recording ID missing")

        val stopped = post("/api/v1/road-trips/$tripId/stop", "{}")

        assertEquals(409, stopped.statusCode())
        assertTrue(stopped.body().contains("\"conflict\":\"road_recording_empty\""), stopped.body())
        val status = jdbc.queryForObject("SELECT status FROM road_trip_entry WHERE id = ?", String::class.java, UUID.fromString(tripId))
        assertEquals("RECORDING", status)
    }

    @Test
    fun `one GPS fix can be stopped and the same stop retried without touching another trip`() {
        val started = post("/api/v1/road-trips/recordings", """{"title":"One fix"}""")
        assertEquals(201, started.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(started.body())?.groupValues?.get(1)
            ?: error("Recording ID missing")
        val tripUuid = UUID.fromString(tripId)
        val fix = post("/api/v1/road-trips/$tripId/points", """{"points":[{
            "clientSampleId":"${UUID.randomUUID()}","sequenceNo":0,"recordedAt":"${Instant.now()}",
            "latitude":1.0,"longitude":2.0,"accuracyMeters":8.0
        }]}""")
        assertEquals(200, fix.statusCode(), fix.body())
        val stopped = post("/api/v1/road-trips/$tripId/stop", "{}")
        assertEquals(200, stopped.statusCode(), stopped.body())
        assertTrue(stopped.body().contains("\"trackPointCount\":1"), stopped.body())
        val next = post("/api/v1/road-trips/recordings", """{"title":"Independent next recording"}""")
        assertEquals(201, next.statusCode())
        val retry = post("/api/v1/road-trips/$tripId/stop", "{}")
        assertEquals(200, retry.statusCode(), retry.body())
        assertEquals(stopped.body(), retry.body(), "Retry must retain the original completion time and row version")
        assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_entry WHERE user_id = ? AND status = 'RECORDING'", Int::class.java, demoUser))
        assertThrows(io.tripventory.common.NotFoundException::class.java) {
            roadTripService.stopRecording(otherUser, tripUuid)
        }
        roadTripService.delete(demoUser, tripUuid)
        assertEquals(404, post("/api/v1/road-trips/$tripId/stop", "{}").statusCode())
    }

    @Test
    fun `stopping an overlapping recording retains its fix and reports the exact conflict`() {
        val started = post("/api/v1/road-trips/recordings", """{"title":"Overlapping GPS"}""")
        assertEquals(201, started.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(started.body())?.groupValues?.get(1)
            ?: error("Recording ID missing")
        val tripUuid = UUID.fromString(tripId)
        val now = Instant.now()
        val fix = post("/api/v1/road-trips/$tripId/points", """{"points":[{
            "clientSampleId":"${UUID.randomUUID()}","sequenceNo":0,"recordedAt":"$now",
            "latitude":1.0,"longitude":2.0,"accuracyMeters":8.0
        }]}""")
        assertEquals(200, fix.statusCode(), fix.body())
        val conflict = UUID.randomUUID()
        jdbc.update("""INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
            VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)""",
            conflict, demoUser, Timestamp.from(now.minusSeconds(3600)), Timestamp.from(now.plusSeconds(3600)))
        try {
            val stopped = post("/api/v1/road-trips/$tripId/stop", "{}")
            assertEquals(409, stopped.statusCode(), stopped.body())
            assertTrue(stopped.body().contains("\"conflict\":\"road_recording_timeline_overlap\""), stopped.body())
            assertEquals("RECORDING", jdbc.queryForObject("SELECT status FROM road_trip_entry WHERE id = ?", String::class.java, tripUuid))
            assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, tripUuid))
        } finally {
            jdbc.update("DELETE FROM activity WHERE id = ?", conflict)
        }
        val retry = post("/api/v1/road-trips/$tripId/stop", "{}")
        assertEquals(200, retry.statusCode(), retry.body())
        assertTrue(retry.body().contains("\"trackPointCount\":1"), retry.body())
    }

    @Test
    fun `GPS sync mutation is idempotent across retry with the same client mutation ID`() {
        val started = post("/api/v1/road-trips/recordings", """{"title":"Offline retry"}""")
        assertEquals(201, started.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(started.body())?.groupValues?.get(1)
            ?: error("Recording ID missing")
        val mutationId = UUID.randomUUID()
        val sampleId = UUID.randomUUID()
        val recordedAt = Instant.now().minusSeconds(1)
        val body = """{
            "clientMutationId":"$mutationId",
            "mutationType":"ROAD_TRIP_TRACK_APPEND",
            "roadTripTrackAppend":{
              "tripId":"$tripId",
              "points":[{"clientSampleId":"$sampleId","sequenceNo":0,"recordedAt":"$recordedAt","latitude":50.0614,"longitude":19.9366,"accuracyMeters":8.0}]
            }
        }"""

        val first = post("/api/v1/sync/mutations", body)
        val retry = post("/api/v1/sync/mutations", body)

        assertEquals(200, first.statusCode())
        assertEquals(200, retry.statusCode())
        assertEquals(first.body(), retry.body())
        val pointCount = jdbc.queryForObject("SELECT count(*) FROM road_trip_track_point WHERE road_trip_id = ?", Int::class.java, UUID.fromString(tripId))
        assertEquals(1, pointCount)
    }

    @Test
    fun `road trip details are scoped to their owner`() {
        val created = post("/api/v1/road-trips/historical", """{
            "title":"Private trip","startsOn":"2025-08-01","endsOn":"2025-08-02",
            "cityStops":[{"geoEntityId":"20000000-0000-4000-8000-000000000001"}]
        }""")
        assertEquals(201, created.statusCode())
        val tripId = Regex("\"id\":\"([^\"]+)\"").find(created.body())?.groupValues?.get(1)
            ?: error("Road trip ID missing")
        val tripUuid = UUID.fromString(tripId)
        assertEquals(404, post("/api/v1/road-trips/$tripId/stop", "{}").statusCode())
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.NotFoundException::class.java) {
            roadTripService.get(otherUser, tripUuid)
        }
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.NotFoundException::class.java) {
            roadTripService.delete(otherUser, tripUuid)
        }
    }

    @Test
    fun `only one active GPS recording can exist per user`() {
        val first = post("/api/v1/road-trips/recordings", """{"title":"First"}""")
        val second = post("/api/v1/road-trips/recordings", """{"title":"Second"}""")
        assertEquals(201, first.statusCode())
        assertEquals(409, second.statusCode())
    }

    @Test
    fun `visit creation writes no synthetic propagation rows and still merges one stay episode`() {
        val cityId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val countryId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val attractionA = UUID.randomUUID()
        val attractionB = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test museum A')", attractionA)
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Test museum B')", attractionB)
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')", UUID.randomUUID(), cityId, attractionA)
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST')", UUID.randomUUID(), cityId, attractionB)
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'PART_OF', 'TEST')", UUID.randomUUID(), countryId, cityId)
        jdbc.update("INSERT INTO visit_propagation_rule(id, source_entity_type, target_entity_type, relationship_type, enabled) VALUES (?, 'ATTRACTION', 'CITY', 'CONTAINS', TRUE)", UUID.randomUUID())
        jdbc.update("INSERT INTO visit_propagation_rule(id, source_entity_type, target_entity_type, relationship_type, enabled) VALUES (?, 'CITY', 'TERRITORIAL_UNIT', 'PART_OF', TRUE)", UUID.randomUUID())
        val stay = UUID.randomUUID()
        val first = post("/api/v1/visits", """{"geoEntityId":"$attractionA","precision":"EXACT_DAY","startsOn":"2025-10-10","endsOn":"2025-10-10","stayGroupId":"$stay"}""")
        val second = post("/api/v1/visits", """{"geoEntityId":"$attractionB","precision":"DATE_RANGE","startsOn":"2025-10-09","endsOn":"2025-10-12","stayGroupId":"$stay"}""")
        assertEquals(201, first.statusCode())
        assertEquals(201, second.statusCode())
        val synthetic = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND stay_group_id = ? AND source = 'DERIVED_PROPAGATION'", Int::class.java, demoUser, stay)
        assertEquals(0, synthetic)
        val attractionRows = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND stay_group_id = ?", Int::class.java, demoUser, stay)
        assertEquals(2, attractionRows)
    }


    @Test
    fun `country category statistics are available independently of enabled headline definitions`() {
        val expectedCodes = setOf(
            "UN_MEMBER_STATE", "UN_OBSERVER_STATE", "SOVEREIGN_STATE", "ISO_3166_1_ENTITY",
            "UK_CONSTITUENT_COUNTRY", "ISO_EXPANDED", "DEPENDENT_TERRITORY", "DE_FACTO_ENTITY",
            "DISPUTED_AREA", "SPECIAL_AREA", "CROWN_DEPENDENCY", "ASSOCIATED_STATE",
            "SPECIAL_ADMINISTRATIVE_REGION", "DE_FACTO_KOSOVO", "DE_FACTO_NORTHERN_CYPRUS", "DE_FACTO_CAUCASUS",
            "DE_FACTO_TAIWAN", "DE_FACTO_TRANSNISTRIA", "DE_FACTO_SOMALILAND",
            "ISO_EXPANDED_BQ", "ISO_EXPANDED_GG", "ISO_EXPANDED_SH", "ISO_EXPANDED_SJ"
        )
        countryCatalogService.updateIncludedCategories(demoUser, setOf("DE_FACTO_ENTITY"), null, "en")
        val progress = countryCatalogService.progress(demoUser, "en")
        assertEquals(expectedCodes, progress.categoryProgress.map { it.code }.toSet())
        assertTrue(progress.categoryProgress.single { it.code == "ISO_3166_1_ENTITY" }.totalCount > 0)
        assertFalse(progress.categoryProgress.single { it.code == "ISO_3166_1_ENTITY" }.included)
        assertTrue(progress.categoryProgress.single { it.code == "DE_FACTO_ENTITY" }.included)
        assertEquals(1, progress.categoryProgress.count { it.included })
    }

    @Test
    fun `ISO Expanded groups each replace their composite entity and add seven entries together`() {
        val progress = countryCatalogService.progress(demoUser, "en")
        val base = setOf("UN_MEMBER_STATE", "ISO_3166_1_ENTITY")
        fun total(extra: Set<String>) = progress.countries.count { it.counts(base + extra) }
        val baseline = total(emptySet())
        assertEquals(2, total(setOf("ISO_EXPANDED_BQ")) - baseline)
        assertEquals(2, total(setOf("ISO_EXPANDED_GG")) - baseline)
        assertEquals(2, total(setOf("ISO_EXPANDED_SH")) - baseline)
        assertEquals(1, total(setOf("ISO_EXPANDED_SJ")) - baseline)
        assertEquals(7, total(setOf("ISO_EXPANDED_BQ", "ISO_EXPANDED_GG", "ISO_EXPANDED_SH", "ISO_EXPANDED_SJ")) - baseline)
    }

    @Test
    fun `historical road trip city stops count as visited country without separate visit episode`() {
        val germanyId = UUID.fromString("10000000-0000-4000-8000-000000000002")
        val frankfurtId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val date = java.time.LocalDate.of(2025, 6, 14)

        val before = countryCatalogService.progress(demoUser, "de-DE")
        assertEquals(false, before.countries.single { it.geoEntityId == germanyId }.visited)

        roadTripService.createHistorical(
            userId = demoUser,
            title = "Frankfurt historical trip",
            startsOn = date,
            endsOn = date,
            cityStops = listOf(HistoricalCityStopInput(frankfurtId, arrivalOn = date, departureOn = date)),
            notes = null,
            travelMode = TravelMode.TRAIN,
            languageTag = "de-DE"
        )

        val after = countryCatalogService.progress(demoUser, "de-DE")
        val germany = after.countries.single { it.geoEntityId == germanyId }
        assertTrue(germany.visited, "A completed historical city stop must count towards its parent country")
        assertEquals("2025-06-14", germany.lastVisitedOn)
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?", Int::class.java, demoUser, frankfurtId))
    }

    @Test
    fun `Western Sahara city visit such as Dakhla follows the users explicit counting option`() {
        val westernSaharaId = jdbc.queryForObject(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'EH'",
            UUID::class.java
        )
        val dakhlaId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'CITY', 'Dakhla', 'ACTIVE')",
            dakhlaId
        )
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST_DAKHLA')",
            UUID.randomUUID(), westernSaharaId, dakhlaId
        )
        val visit = post("/api/v1/visits", """{"geoEntityId":"$dakhlaId","precision":"EXACT_DAY","startsOn":"2025-11-10","endsOn":"2025-11-10","stayGroupId":"${UUID.randomUUID()}"}""")
        assertEquals(201, visit.statusCode())

        val selected = setOf("ISO_3166_1_ENTITY", "DISPUTED_AREA")
        countryCatalogService.updateIncludedCategories(demoUser, selected, false, "en")
        assertTrue(
            !countryCatalogService.progress(demoUser, "en").countries.single { it.geoEntityId == westernSaharaId }.visited,
            "A city visit must not count Western Sahara when the user turns this option off"
        )

        countryCatalogService.updateIncludedCategories(demoUser, selected, true, "en")
        assertTrue(
            countryCatalogService.progress(demoUser, "en").countries.single { it.geoEntityId == westernSaharaId }.visited,
            "The same explicit Dakhla visit must count when the user enables this option"
        )
    }

    @Test
    fun `airport containment does not automatically create a city visit`() {
        val airportId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val cityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val countryId = UUID.fromString("10000000-0000-4000-8000-000000000001")
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'LOCATED_IN', 'TEST') ON CONFLICT DO NOTHING", UUID.randomUUID(), cityId, airportId)
        jdbc.update("INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'PART_OF', 'TEST') ON CONFLICT DO NOTHING", UUID.randomUUID(), countryId, cityId)
        val response = post("/api/v1/visits", """{"geoEntityId":"$airportId","precision":"EXACT_DAY","startsOn":"2025-10-10","endsOn":"2025-10-10","stayGroupId":"${UUID.randomUUID()}"}""")
        assertEquals(201, response.statusCode())
        val cityCount = jdbc.queryForObject("SELECT count(*) FROM visit_episode WHERE user_id = ? AND geo_entity_id = ?", Int::class.java, demoUser, cityId)
        assertEquals(0, cityCount)
        val poland = countryCatalogService.progress(demoUser, "pl-PL").countries.single { it.geoEntityId == countryId }
        assertTrue(!poland.visited, "Airport transit alone must not count as a country visit")
    }

    @Test
    fun `explicit parent visit links require an identical stay group`() {
        val cityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val attractionId = UUID.randomUUID()
        jdbc.update("INSERT INTO geo_entity(id, entity_type, canonical_name) VALUES (?, 'ATTRACTION', 'Stay group test attraction')", attractionId)
        jdbc.update(
            "INSERT INTO geo_entity_relationship(id, parent_geo_entity_id, child_geo_entity_id, relationship_type, source_code) VALUES (?, ?, ?, 'CONTAINS', 'TEST') ON CONFLICT DO NOTHING",
            UUID.randomUUID(), cityId, attractionId
        )
        val parentStay = UUID.randomUUID()
        val childStay = UUID.randomUUID()
        val parent = post("/api/v1/visits", """{
            "geoEntityId":"$cityId","precision":"EXACT_DAY","startsOn":"2025-10-10","endsOn":"2025-10-10","stayGroupId":"$parentStay"
        }""")
        assertEquals(201, parent.statusCode())
        val parentId = Regex("\"id\":\"([^\"]+)\"").find(parent.body())?.groupValues?.get(1)
            ?: error("Parent visit ID missing")
        val child = post("/api/v1/visits", """{
            "geoEntityId":"$attractionId","precision":"EXACT_DAY","startsOn":"2025-10-10","endsOn":"2025-10-10",
            "stayGroupId":"$childStay","parentEpisodeId":"$parentId"
        }""")
        assertEquals(409, child.statusCode())
    }

    @Test
    fun `CSV preview preserves original rows and commit creates unconfirmed flights`() {
        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
AB123,KRK,FRA,2027-06-17T08:00:00,Europe/Warsaw,+02:00,2027-06-17T09:30:00,Europe/Berlin,+02:00
"""
        val preview = post("/api/v1/imports/flights/csv/preview", """{"csvText":${objectMapperEscape(csv)}}""")
        assertEquals(201, preview.statusCode())
        assertTrue(preview.body().contains("AB123"))
        assertTrue(preview.body().contains("2027-06-17T08:00:00"))
        assertTrue(preview.body().contains("READY"))
        val batchId = Regex("\"batchId\":\"([^\"]+)\"").find(preview.body())?.groupValues?.get(1)
            ?: error("Batch ID missing")
        val committed = post("/api/v1/imports/flights/csv/$batchId/commit", "{}")
        assertEquals(200, committed.statusCode())
        assertTrue(committed.body().contains("COMMITTED"))
        val row = jdbc.queryForObject("SELECT row_state FROM csv_import_row WHERE batch_id = ?", String::class.java, UUID.fromString(batchId))
        assertEquals("COMMITTED", row)
        val status = jdbc.queryForObject("SELECT flight_status FROM flight_activity WHERE flight_number = 'AB123' AND user_id = ?", String::class.java, demoUser)
        assertEquals("UNCONFIRMED", status)
    }

    @Test
    fun `CSV import rejects more than five thousand data rows before staging`() {
        val header = "flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset"
        val rows = (1..5001).joinToString("\n") { index ->
            "AB$index,KRK,FRA,2027-06-17T08:00:00,Europe/Warsaw,+02:00,2027-06-17T09:30:00,Europe/Berlin,+02:00"
        }
        val response = post(
            "/api/v1/imports/flights/csv/preview",
            """{"csvText":${objectMapperEscape("$header\n$rows")}}"""
        )
        assertEquals(400, response.statusCode())
        val batches = jdbc.queryForObject("SELECT count(*) FROM csv_import_batch WHERE user_id = ?", Int::class.java, demoUser)
        assertEquals(0, batches)
    }

    @Test
    fun `flight detail exposes scheduled and actual values with field provenance and is user scoped`() {
        searchDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selectDemoFlight().body())?.groupValues?.get(1) ?: error("Flight ID missing")
        val mapper = tools.jackson.databind.ObjectMapper()

        val planned = get("/api/v1/flights/$flightId")
        assertEquals(200, planned.statusCode(), planned.body())
        val plannedJson = mapper.readTree(planned.body())
        assertEquals("PLANNED", plannedJson["status"].asString())
        assertEquals(0, plannedJson["rowVersion"].asLong())
        assertTrue(plannedJson["flight"]["scheduledDeparture"].isObject || plannedJson["flight"]["scheduledDeparture"].isString())
        assertTrue(plannedJson.path("actualDeparture").isAbsent())
        assertTrue(plannedJson.path("provenance").path("actualDeparture").isAbsent())
        assertTrue(plannedJson.path("manualCorrectionAt").isAbsent())

        val corrected = postPatch("/api/v1/flights/$flightId", """{
          "expectedVersion":0,"status":"COMPLETED",
          "actualDeparture":{"localDateTime":"2027-06-15T06:35:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
          "actualArrival":{"localDateTime":"2027-06-15T08:10:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"},
          "actualAircraftRegistration":"D-ABCD"
        }""")
        assertEquals(200, corrected.statusCode(), corrected.body())

        val detail = mapper.readTree(get("/api/v1/flights/$flightId").body())
        assertEquals("COMPLETED", detail["status"].asString())
        assertEquals(1, detail["rowVersion"].asLong())
        assertEquals("D-ABCD", detail["actualAircraftRegistration"].asString())
        assertEquals("MANUAL_USER", detail["provenance"]["actualDeparture"].asString())
        assertEquals("MANUAL_USER", detail["provenance"]["actualArrival"].asString())
        assertEquals("MANUAL_USER", detail["provenance"]["aircraftRegistration"].asString())
        assertTrue(detail.path("provenance").path("actualDestination").isAbsent())
        assertTrue(detail["manualCorrectionAt"].isString())

        assertEquals(404, get("/api/v1/flights/99999999-9999-4999-8999-999999999999").statusCode())
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        val foreignFlightId = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               SELECT ?, ?, 'FLIGHT', 'PLANNED', scheduled_departure_at, scheduled_arrival_at
                 FROM flight_activity WHERE activity_id = ?""".trimIndent(),
            foreignFlightId, otherUser, UUID.fromString(flightId)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                   activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, aircraft_type_code
               )
               SELECT ?, ?, provider_code, 'foreign:' || provider_candidate_id, flight_number,
                      marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                      scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                      scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, aircraft_type_code
                 FROM flight_activity WHERE activity_id = ?""".trimIndent(),
            foreignFlightId, otherUser, UUID.fromString(flightId)
        )
        assertEquals(404, get("/api/v1/flights/$foreignFlightId").statusCode(), "another user's flight must not be readable")
        jdbc.update("UPDATE activity SET deleted_at = now() WHERE id = ?", UUID.fromString(flightId))
        assertEquals(404, get("/api/v1/flights/$flightId").statusCode(), "soft-deleted flight must not be readable")
    }

    @Test
    fun `diverted arrival is labelled with the landing airport zone and rejects an offset invalid there`() {
        searchDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selectDemoFlight().body())?.groupValues?.get(1) ?: error("Flight ID missing")
        fun divert(offset: String) = postPatch("/api/v1/flights/$flightId", """{
          "expectedVersion":0,"status":"DIVERTED",
          "actualDeparture":{"localDateTime":"2027-06-15T06:35:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
          "actualArrival":{"localDateTime":"2027-06-15T08:20:00","timeZoneId":"Europe/Berlin","utcOffset":"$offset"},
          "actualDestinationIata":"CDG"
        }""")

        // Paris is on +02:00 in June, so +01:00 cannot be the local offset where the flight landed.
        val rejected = divert("+01:00")
        assertEquals(400, rejected.statusCode(), rejected.body())
        assertEquals(0L, jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, UUID.fromString(flightId)))

        val accepted = divert("+02:00")
        assertEquals(200, accepted.statusCode(), accepted.body())
        val zones = jdbc.queryForMap(
            "SELECT actual_departure_zone, actual_arrival_zone, actual_arrival_at FROM flight_activity WHERE activity_id = ?",
            UUID.fromString(flightId)
        )
        assertEquals("Europe/Warsaw", zones["actual_departure_zone"])
        assertEquals("Europe/Paris", zones["actual_arrival_zone"], "the client-sent scheduled zone must not label a diverted arrival")
        val detail = tools.jackson.databind.ObjectMapper().readTree(get("/api/v1/flights/$flightId").body())
        assertEquals("Europe/Paris", detail["actualArrival"]["timeZoneId"].asString())
    }

    @Test
    fun `stale expected version is rejected without changing the flight or its audit trail`() {
        searchDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selectDemoFlight().body())?.groupValues?.get(1) ?: error("Flight ID missing")
        val first = postPatch("/api/v1/flights/$flightId", """{"expectedVersion":0,"status":"CANCELLED"}""")
        assertEquals(200, first.statusCode(), first.body())

        val stale = postPatch("/api/v1/flights/$flightId", """{"expectedVersion":0,"status":"CANCELLED"}""")
        assertEquals(409, stale.statusCode(), stale.body())
        val version = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, UUID.fromString(flightId))
        assertEquals(1L, version)
        val audits = jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, UUID.fromString(flightId))
        assertEquals(1, audits)
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    fun `concurrent corrections with the same expected version let exactly one win`() {
        searchDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selectDemoFlight().body())?.groupValues?.get(1) ?: error("Flight ID missing")
        val body = """{"expectedVersion":0,"status":"CANCELLED"}"""

        // Both requests wait on one gate so they are released together instead of running back to back.
        val startGate = java.util.concurrent.CountDownLatch(1)
        val first = CompletableFuture.supplyAsync { startGate.await(); postPatch("/api/v1/flights/$flightId", body) }
        val second = CompletableFuture.supplyAsync { startGate.await(); postPatch("/api/v1/flights/$flightId", body) }
        startGate.countDown()
        val responses = listOf(first.get(15, TimeUnit.SECONDS), second.get(15, TimeUnit.SECONDS))

        assertEquals(listOf(200, 409), responses.map { it.statusCode() }.sorted())
        val version = jdbc.queryForObject("SELECT row_version FROM activity WHERE id = ?", Long::class.java, UUID.fromString(flightId))
        assertEquals(1L, version)
        val audits = jdbc.queryForObject("SELECT count(*) FROM flight_change_audit WHERE activity_id = ?", Int::class.java, UUID.fromString(flightId))
        assertEquals(1, audits)
    }

    @Test
    fun `flight lifecycle completion stores manual provenance and cannot reopen terminal flights`() {
        searchDemoFlight()
        val selected = selectDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selected.body())?.groupValues?.get(1)
            ?: error("Flight ID missing")
        val emptyHistory = get("/api/v1/flights/$flightId/history")
        assertEquals(200, emptyHistory.statusCode(), emptyHistory.body())
        assertEquals(0, tools.jackson.databind.ObjectMapper().readTree(emptyHistory.body()).size())

        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        val foreignFlightId = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at)
               SELECT ?, ?, 'FLIGHT', 'PLANNED', scheduled_departure_at, scheduled_arrival_at
                 FROM flight_activity WHERE activity_id = ?""".trimIndent(),
            foreignFlightId, otherUser, UUID.fromString(flightId)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                   activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                   marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                   scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                   scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, aircraft_type_code
               )
               SELECT ?, ?, provider_code, 'foreign:' || provider_candidate_id, flight_number,
                      marketing_carrier_code, operating_carrier_code, origin_airport_id, destination_airport_id,
                      scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                      scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at, aircraft_type_code
                 FROM flight_activity WHERE activity_id = ?""".trimIndent(),
            foreignFlightId, otherUser, UUID.fromString(flightId)
        )
        jdbc.update(
            "INSERT INTO flight_change_audit(id, user_id, activity_id, change_source, changed_fields, previous_values, new_values) " +
                "VALUES (?, ?, ?, 'MANUAL_USER', jsonb_build_array('status'), jsonb_build_object('status','PLANNED'), jsonb_build_object('status','COMPLETED'))",
            UUID.randomUUID(), otherUser, foreignFlightId
        )
        assertEquals(404, get("/api/v1/flights/$foreignFlightId/history").statusCode())

        val completed = postPatch("/api/v1/flights/$flightId", """{
          "expectedVersion":0,"status":"COMPLETED",
          "actualDeparture":{"localDateTime":"2027-06-15T06:35:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
          "actualArrival":{"localDateTime":"2027-06-15T08:10:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"},
          "actualAircraftRegistration":"D-ABCD"
        }""")
        assertEquals(200, completed.statusCode(), completed.body())
        val source = jdbc.queryForObject("SELECT actual_departure_source FROM flight_activity WHERE activity_id = ?", String::class.java, UUID.fromString(flightId))
        assertEquals("MANUAL_USER", source)
        val history = get("/api/v1/flights/$flightId/history")
        assertEquals(200, history.statusCode(), history.body())
        val historyJson = tools.jackson.databind.ObjectMapper().readTree(history.body())
        assertEquals(1, historyJson.size())
        assertEquals("MANUAL_USER", historyJson[0]["source"].asString())
        assertTrue(historyJson[0]["changedFields"].isArray)
        assertTrue((0 until historyJson[0]["changedFields"].size()).any { historyJson[0]["changedFields"][it].asString() == "status" })
        assertTrue(historyJson[0]["previousValues"].isObject)
        assertTrue(historyJson[0]["newValues"].isObject)
        assertEquals("COMPLETED", historyJson[0]["newValues"]["status"].asString())

        val terminalChange = postPatch("/api/v1/flights/$flightId", """{"expectedVersion":1,"status":"PLANNED"}""")
        assertEquals(409, terminalChange.statusCode())
        assertEquals(1, tools.jackson.databind.ObjectMapper().readTree(get("/api/v1/flights/$flightId/history").body()).size())
        assertEquals(404, get("/api/v1/flights/99999999-9999-4999-8999-999999999999/history").statusCode())

        jdbc.update("UPDATE activity SET deleted_at = now() WHERE id = ?", UUID.fromString(flightId))
        assertEquals(404, get("/api/v1/flights/$flightId/history").statusCode())
    }

    @Test
    fun `flight statistics aggregates current year and all time across lifecycle transitions CSV imports and timezones`() {
        val mapper = tools.jackson.databind.ObjectMapper()
        val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val fraId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val cdgId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val krkFraKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0777, 19.7848),
            io.tripventory.shared.domain.GeoCoordinate(50.0379, 8.5622)
        )
        val krkCdgKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0777, 19.7848),
            io.tripventory.shared.domain.GeoCoordinate(49.0097, 2.5479)
        )
        val fraCdgKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0379, 8.5622),
            io.tripventory.shared.domain.GeoCoordinate(49.0097, 2.5479)
        )

        // 1. Empty user history
        val emptyResp = get("/api/v1/flights/statistics?timeZone=Europe/Warsaw&year=2027")
        assertEquals(200, emptyResp.statusCode(), emptyResp.body())
        val emptyJson = mapper.readTree(emptyResp.body())
        assertEquals(2027, emptyJson["referenceYear"].asInt())
        assertEquals("Europe/Warsaw", emptyJson["timeZoneId"].asString())
        assertEquals(0, emptyJson["allTime"]["completedFlightCount"].asInt())
        assertEquals(0.0, emptyJson["allTime"]["flownDistanceKm"].asDouble(), 1e-6)
        assertFalse(emptyJson["allTime"]["partialFlownDistance"].asBoolean())
        assertFalse(emptyJson["methodology"]["actualFlownGpsDistance"].asBoolean())
        assertEquals("AIRPORT_GREAT_CIRCLE_HAVERSINE_ESTIMATE", emptyJson["methodology"]["methodCode"].asString())

        // 2. Select planned flight KRK -> FRA in 2027: counted in planned only, never flown
        searchDemoFlight()
        val selected = selectDemoFlight()
        val flightId = Regex("\"id\":\"([^\"]+)\"").find(selected.body())?.groupValues?.get(1) ?: error("Missing flight ID")
        val plannedJson = mapper.readTree(get("/api/v1/flights/statistics?timeZone=UTC&year=2027").body())
        assertEquals(0, plannedJson["currentYear"]["completedFlightCount"].asInt())
        assertEquals(1, plannedJson["currentYear"]["plannedFlightCount"].asInt())
        assertEquals(0.0, plannedJson["currentYear"]["flownDistanceKm"].asDouble(), 1e-6)
        assertEquals(krkFraKm, plannedJson["currentYear"]["plannedDistanceKm"].asDouble(), 0.01)

        // 3. Complete flight KRK -> FRA: moves from planned to flown
        val completed = postPatch(
            "/api/v1/flights/$flightId",
            """{
              "expectedVersion":0,"status":"COMPLETED",
              "actualDeparture":{"localDateTime":"2027-06-15T06:35:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
              "actualArrival":{"localDateTime":"2027-06-15T08:10:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"}
            }"""
        )
        assertEquals(200, completed.statusCode(), completed.body())

        // 4. Import 3 flights via CSV (all start UNCONFIRMED):
        //    - Leg 2 of multi-leg itinerary in 2027: FRA -> CDG (we will complete it)
        //    - Diverted flight in 2027: KRK -> FRA diverted to CDG
        //    - Unconfirmed CSV flight in 2027: FRA -> CDG (stays UNCONFIRMED)
        //    - Cancelled flight in 2027: KRK -> CDG (will be cancelled -> excluded)
        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
TV2002,FRA,CDG,2027-06-15T11:00:00,Europe/Berlin,+02:00,2027-06-15T12:20:00,Europe/Paris,+02:00
TV2003,KRK,FRA,2027-07-10T09:00:00,Europe/Warsaw,+02:00,2027-07-10T10:35:00,Europe/Berlin,+02:00
TV2004,FRA,CDG,2027-08-12T14:00:00,Europe/Berlin,+02:00,2027-08-12T15:20:00,Europe/Paris,+02:00
TV2005,KRK,CDG,2027-09-01T10:00:00,Europe/Warsaw,+02:00,2027-09-01T12:15:00,Europe/Paris,+02:00
"""
        val preview = post("/api/v1/imports/flights/csv/preview", """{"csvText":${objectMapperEscape(csv)}}""")
        assertEquals(201, preview.statusCode(), preview.body())
        val batchId = mapper.readTree(preview.body())["batchId"].asString()
        val commit = post("/api/v1/imports/flights/csv/$batchId/commit", "{}")
        assertEquals(200, commit.statusCode(), commit.body())

        val flights = mapper.readTree(get("/api/v1/flights").body())
        fun idFor(number: String) = flights.first { it["flight"]["flightNumber"].asString() == number }["id"].asString()

        // Complete leg 2 (FRA -> CDG)
        assertEquals(
            200,
            postPatch(
                "/api/v1/flights/${idFor("TV2002")}",
                """{
                  "expectedVersion":0,"status":"COMPLETED",
                  "actualDeparture":{"localDateTime":"2027-06-15T11:05:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"},
                  "actualArrival":{"localDateTime":"2027-06-15T12:25:00","timeZoneId":"Europe/Paris","utcOffset":"+02:00"}
                }"""
            ).statusCode()
        )
        // Divert TV2003 (scheduled KRK -> FRA) to CDG
        assertEquals(
            200,
            postPatch(
                "/api/v1/flights/${idFor("TV2003")}",
                """{
                  "expectedVersion":0,"status":"DIVERTED",
                  "actualDeparture":{"localDateTime":"2027-07-10T09:05:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
                  "actualArrival":{"localDateTime":"2027-07-10T11:20:00","timeZoneId":"Europe/Paris","utcOffset":"+02:00"},
                  "actualDestinationIata":"CDG"
                }"""
            ).statusCode()
        )
        // Cancel TV2005
        assertEquals(
            200,
            postPatch("/api/v1/flights/${idFor("TV2005")}", """{"expectedVersion":0,"status":"CANCELLED"}""").statusCode()
        )

        // 5. Insert a year-boundary completed flight (2026-12-31T23:30:00Z) for demoUser,
        //    plus a flight belonging to another user to verify strict user isolation.
        insertCompletedFlightDirectly(demoUser, krkId, fraId, Instant.parse("2026-12-31T23:30:00Z"), Instant.parse("2027-01-01T01:05:00Z"), "BOUNDARY-1")
        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        insertCompletedFlightDirectly(otherUser, krkId, cdgId, Instant.parse("2027-03-01T08:00:00Z"), Instant.parse("2027-03-01T10:15:00Z"), "OTHER-USER-1")

        // Verify Europe/Warsaw for 2027: boundary flight (2027-01-01T00:30+01:00) IS in 2027!
        val warsaw2027 = mapper.readTree(get("/api/v1/flights/statistics?timeZone=Europe/Warsaw&year=2027").body())
        assertEquals(4, warsaw2027["currentYear"]["completedFlightCount"].asInt())
        assertEquals(3, warsaw2027["currentYear"]["completedOnScheduledRouteCount"].asInt())
        assertEquals(1, warsaw2027["currentYear"]["divertedFlightCount"].asInt())
        assertEquals(0, warsaw2027["currentYear"]["plannedFlightCount"].asInt())
        assertEquals(1, warsaw2027["currentYear"]["unconfirmedFlightCount"].asInt())
        assertEquals(1, warsaw2027["currentYear"]["cancelledFlightCount"].asInt())
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm + krkFraKm, warsaw2027["currentYear"]["flownDistanceKm"].asDouble(), 0.05)
        assertEquals(fraCdgKm, warsaw2027["currentYear"]["unconfirmedDistanceKm"].asDouble(), 0.05)
        assertEquals(12, warsaw2027["monthlyActivity"].size())
        assertEquals(1, warsaw2027["monthlyActivity"][0]["completedFlightCount"].asInt()) // Jan boundary flight in Europe/Warsaw
        assertTrue(warsaw2027["availableYears"].toString().contains("2027"))

        // Verify UTC for 2027: boundary flight (2026-12-31T23:30Z) is in 2026, NOT 2027, while allTime still includes all 4!
        val utc2027 = mapper.readTree(get("/api/v1/flights/statistics?timeZone=UTC&year=2027").body())
        assertEquals(3, utc2027["currentYear"]["completedFlightCount"].asInt())
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm, utc2027["currentYear"]["flownDistanceKm"].asDouble(), 0.05)
        assertEquals(4, utc2027["allTime"]["completedFlightCount"].asInt())
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm + krkFraKm, utc2027["allTime"]["flownDistanceKm"].asDouble(), 0.05)
        assertEquals(12, utc2027["monthlyActivity"].size())
        assertEquals(0, utc2027["monthlyActivity"][0]["completedFlightCount"].asInt()) // Jan has 0 in UTC (flight was Dec 2026)

        // Verify invalid timezone returns 400
        val badTz = get("/api/v1/flights/statistics?timeZone=Not/A_Zone")
        assertEquals(400, badTz.statusCode())
    }

    @Test
    fun `flight statistics counts historical airports without IATA codes and marks missing coordinates as partial`() {
        val mapper = tools.jackson.databind.ObjectMapper()
        val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val historicalAirportId = UUID.randomUUID()
        val missingCoordAirportId = UUID.randomUUID()
        try {
            // Historical airport: closed, current_iata_code IS NULL, has canonical coordinates (Berlin Tempelhof)
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Berlin Tempelhof Airport', 'HISTORICAL')",
                historicalAirportId
            )
            jdbc.update(
                "INSERT INTO airport_detail(geo_entity_id, current_iata_code, current_icao_code, latitude, longitude, timezone_id) VALUES (?, NULL, 'EDDI', 52.4730, 13.4039, 'Europe/Berlin')",
                historicalAirportId
            )
            // Airport missing coordinates
            jdbc.update(
                "INSERT INTO geo_entity(id, entity_type, canonical_name, lifecycle_status) VALUES (?, 'AIRPORT', 'Unknown Strip', 'ACTIVE')",
                missingCoordAirportId
            )
            jdbc.update(
                "INSERT INTO airport_detail(geo_entity_id, current_iata_code, latitude, longitude, timezone_id) VALUES (?, NULL, NULL, NULL, 'UTC')",
                missingCoordAirportId
            )

            insertCompletedFlightDirectly(demoUser, krkId, historicalAirportId, Instant.parse("2025-05-01T10:00:00Z"), Instant.parse("2025-05-01T11:15:00Z"), "HIST-1")
            insertCompletedFlightDirectly(demoUser, krkId, missingCoordAirportId, Instant.parse("2025-05-02T10:00:00Z"), Instant.parse("2025-05-02T11:15:00Z"), "MISSING-1")

            val response = get("/api/v1/flights/statistics?timeZone=UTC&year=2025")
            assertEquals(200, response.statusCode(), response.body())
            val json = mapper.readTree(response.body())
            val expectedHistKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
                io.tripventory.shared.domain.GeoCoordinate(50.0777, 19.7848),
                io.tripventory.shared.domain.GeoCoordinate(52.4730, 13.4039)
            )
            assertEquals(2, json["currentYear"]["completedFlightCount"].asInt())
            assertEquals(1, json["currentYear"]["flownSegmentsWithDistance"].asInt())
            assertEquals(1, json["currentYear"]["flownSegmentsMissingCoordinates"].asInt())
            assertTrue(json["currentYear"]["partialFlownDistance"].asBoolean())
            assertEquals(expectedHistKm, json["currentYear"]["flownDistanceKm"].asDouble(), 0.05)
        } finally {
            jdbc.update("DELETE FROM flight_activity WHERE user_id = ? AND provider_candidate_id IN ('HIST-1', 'MISSING-1')", demoUser)
            jdbc.update("DELETE FROM activity WHERE user_id = ?", demoUser)
            jdbc.update("DELETE FROM airport_detail WHERE geo_entity_id IN (?, ?)", historicalAirportId, missingCoordAirportId)
            jdbc.update("DELETE FROM geo_entity WHERE id IN (?, ?)", historicalAirportId, missingCoordAirportId)
        }
    }

    @Test
    fun `dashboard summary aggregates account-scoped air distance, visits, countries, and secondary GPS road trips`() {
        // Other tests in this shared-container class may change country counting preferences; start from catalogue defaults.
        jdbc.update("DELETE FROM user_country_category_preference WHERE user_id = ?", demoUser)
        jdbc.update("DELETE FROM user_country_counting_options WHERE user_id = ?", demoUser)
        val mapper = tools.jackson.databind.ObjectMapper()
        val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val fraId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val cdgId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val krkFraKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0777, 19.7848),
            io.tripventory.shared.domain.GeoCoordinate(50.0379, 8.5622)
        )
        val krkCdgKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0777, 19.7848),
            io.tripventory.shared.domain.GeoCoordinate(49.0097, 2.5479)
        )
        val fraCdgKm = io.tripventory.shared.domain.FlightDistanceCalculator.greatCircleKm(
            io.tripventory.shared.domain.GeoCoordinate(50.0379, 8.5622),
            io.tripventory.shared.domain.GeoCoordinate(49.0097, 2.5479)
        )

        // 1. Empty account history returns clean zeros
        val emptyResp = get("/api/v1/dashboard/summary?timeZone=UTC&year=2027")
        assertEquals(200, emptyResp.statusCode(), emptyResp.body())
        val emptyJson = mapper.readTree(emptyResp.body())
        assertEquals(2027, emptyJson["referenceYear"].asInt())
        assertEquals("UTC", emptyJson["timeZoneId"].asString())
        assertEquals(0, emptyJson["totalFlights"].asInt())
        assertEquals(0, emptyJson["completedFlights"].asInt())
        assertEquals(0, emptyJson["plannedFlights"].asInt())
        assertEquals(0, emptyJson["unconfirmedFlights"].asInt())
        assertEquals(0, emptyJson["cancelledFlights"].asInt())
        assertEquals(0.0, emptyJson["airDistanceThisYearKm"].asDouble(), 1e-6)
        assertEquals(0.0, emptyJson["airDistanceAllTimeKm"].asDouble(), 1e-6)
        assertEquals(0, emptyJson["flightsMissingDistanceThisYear"].asInt())
        assertEquals(0, emptyJson["flightsMissingDistance"].asInt())
        assertFalse(emptyJson["partialAirDistance"].asBoolean())
        assertEquals(0, emptyJson["visitedPlaces"].asInt())
        assertEquals(0, emptyJson["visitedCountries"].asInt())
        assertEquals(0, emptyJson["totalRoadTrips"].asInt())
        assertEquals(0, emptyJson["completedRoadTrips"].asInt())
        assertEquals(0, emptyJson["activeRecordings"].asInt())
        assertEquals(0.0, emptyJson["gpsRecordedRoadDistanceKm"].asDouble(), 1e-6)

        // 2. Seed another user's data to guarantee strict account isolation
        val krakowCityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val frankfurtCityId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val parisCityId = UUID.fromString("20000000-0000-4000-8000-000000000003")

        jdbc.update("INSERT INTO app_user(id) VALUES (?) ON CONFLICT (id) DO NOTHING", otherUser)
        insertCompletedFlightDirectly(otherUser, krkId, cdgId, Instant.parse("2027-04-01T08:00:00Z"), Instant.parse("2027-04-01T10:15:00Z"), "DASH-OTHER-FLIGHT")
        roadTripService.createHistorical(
            userId = otherUser,
            title = "Other user trip",
            startsOn = java.time.LocalDate.of(2027, 2, 1),
            endsOn = java.time.LocalDate.of(2027, 2, 3),
            cityStops = listOf(HistoricalCityStopInput(krakowCityId), HistoricalCityStopInput(parisCityId)),
            notes = null,
            travelMode = TravelMode.CAR
        )

        // 3. Planned flight does not count toward air distance; otherUser data is isolated
        searchDemoFlight()
        val selected = selectDemoFlight()
        assertEquals(201, selected.statusCode(), selected.body())
        val plannedFlightId = mapper.readTree(selected.body())["id"].asString()

        val plannedJson = mapper.readTree(get("/api/v1/dashboard/summary?timeZone=UTC&year=2027").body())
        assertEquals(1, plannedJson["totalFlights"].asInt())
        assertEquals(0, plannedJson["completedFlights"].asInt())
        assertEquals(1, plannedJson["plannedFlights"].asInt())
        assertEquals(0.0, plannedJson["airDistanceThisYearKm"].asDouble(), 1e-6)
        assertEquals(0.0, plannedJson["airDistanceAllTimeKm"].asDouble(), 1e-6)
        assertEquals(0, plannedJson["visitedPlaces"].asInt())
        assertEquals(0, plannedJson["visitedCountries"].asInt())
        assertEquals(0, plannedJson["totalRoadTrips"].asInt())

        // 4. Complete KRK->FRA in 2027, add boundary flight (2026-12-31T23:30Z), diverted flight, cancelled, unconfirmed, and soft-deleted flight
        assertEquals(
            200,
            postPatch(
                "/api/v1/flights/$plannedFlightId",
                """{
                  "expectedVersion":0,"status":"COMPLETED",
                  "actualDeparture":{"localDateTime":"2027-06-15T06:35:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
                  "actualArrival":{"localDateTime":"2027-06-15T08:10:00","timeZoneId":"Europe/Berlin","utcOffset":"+02:00"}
                }"""
            ).statusCode()
        )
        insertCompletedFlightDirectly(demoUser, fraId, cdgId, Instant.parse("2026-12-31T23:30:00Z"), Instant.parse("2027-01-01T00:50:00Z"), "DASH-BOUNDARY")

        // Soft-deleted flight must be completely excluded
        val deletedActivityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at, deleted_at) VALUES (?, ?, 'FLIGHT', 'SOFT_DELETED', ?, ?, now())",
            deletedActivityId, demoUser, Timestamp.from(Instant.parse("2027-02-01T10:00:00Z")), Timestamp.from(Instant.parse("2027-02-01T12:00:00Z"))
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 origin_airport_id, destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                 actual_departure_local, actual_departure_zone, actual_departure_offset, actual_departure_at,
                 actual_arrival_local, actual_arrival_zone, actual_arrival_offset, actual_arrival_at,
                 flight_status)
               VALUES (?, ?, 'TEST_FIXTURE', 'DASH-DELETED', 'TV999', ?, ?,
                       '2027-02-01 10:00:00', 'UTC', '+00:00', ?, '2027-02-01 12:00:00', 'UTC', '+00:00', ?,
                       '2027-02-01 10:00:00', 'UTC', '+00:00', ?, '2027-02-01 12:00:00', 'UTC', '+00:00', ?,
                       'COMPLETED')""".trimIndent(),
            deletedActivityId, demoUser, krkId, cdgId,
            Timestamp.from(Instant.parse("2027-02-01T10:00:00Z")), Timestamp.from(Instant.parse("2027-02-01T12:00:00Z")),
            Timestamp.from(Instant.parse("2027-02-01T10:00:00Z")), Timestamp.from(Instant.parse("2027-02-01T12:00:00Z"))
        )

        val csv = """flight_number,origin_iata,destination_iata,scheduled_departure_local,scheduled_departure_zone,scheduled_departure_offset,scheduled_arrival_local,scheduled_arrival_zone,scheduled_arrival_offset
TV3001,KRK,FRA,2027-07-10T09:00:00,Europe/Warsaw,+02:00,2027-07-10T10:35:00,Europe/Berlin,+02:00
TV3002,FRA,CDG,2027-08-12T14:00:00,Europe/Berlin,+02:00,2027-08-12T15:20:00,Europe/Paris,+02:00
TV3003,KRK,CDG,2027-09-01T10:00:00,Europe/Warsaw,+02:00,2027-09-01T12:15:00,Europe/Paris,+02:00
"""
        val preview = post("/api/v1/imports/flights/csv/preview", """{"csvText":${objectMapperEscape(csv)}}""")
        val batchId = mapper.readTree(preview.body())["batchId"].asString()
        assertEquals(200, post("/api/v1/imports/flights/csv/$batchId/commit", "{}").statusCode())
        val allFlights = mapper.readTree(get("/api/v1/flights").body())
        fun flightIdFor(num: String) = allFlights.first { it["flight"]["flightNumber"].asString() == num }["id"].asString()

        // Divert TV3001 (KRK -> FRA) to CDG; cancel TV3003; leave TV3002 UNCONFIRMED
        assertEquals(
            200,
            postPatch(
                "/api/v1/flights/${flightIdFor("TV3001")}",
                """{
                  "expectedVersion":0,"status":"DIVERTED",
                  "actualDeparture":{"localDateTime":"2027-07-10T09:05:00","timeZoneId":"Europe/Warsaw","utcOffset":"+02:00"},
                  "actualArrival":{"localDateTime":"2027-07-10T11:20:00","timeZoneId":"Europe/Paris","utcOffset":"+02:00"},
                  "actualDestinationIata":"CDG"
                }"""
            ).statusCode()
        )
        assertEquals(
            200,
            postPatch("/api/v1/flights/${flightIdFor("TV3003")}", """{"expectedVersion":0,"status":"CANCELLED"}""").statusCode()
        )

        // 5. Visits & road trips:
        //    - Explicit city visit (Krakow) + explicit airport visit (KRK, must NOT count toward visitedPlaces/countries)
        //    - Completed retrospective road trip (Krakow -> Frankfurt): Krakow deduplicated with explicit visit -> 2 distinct places, 2 countries (Poland + Germany), 0 GPS distance
        //    - Active GPS recording with 2 track points -> activeRecordings=1, positive gpsRecordedRoadDistanceKm
        assertEquals(
            201,
            post("/api/v1/visits", """{"geoEntityId":"$krakowCityId","precision":"EXACT_DAY","startsOn":"2027-06-14","endsOn":"2027-06-14"}""").statusCode()
        )
        assertEquals(
            201,
            post("/api/v1/visits", """{"geoEntityId":"$krkId","precision":"EXACT_DAY","startsOn":"2027-06-15","endsOn":"2027-06-15"}""").statusCode()
        )
        roadTripService.createHistorical(
            userId = demoUser,
            title = "Krakow to Frankfurt",
            startsOn = java.time.LocalDate.of(2026, 5, 1),
            endsOn = java.time.LocalDate.of(2026, 5, 2),
            cityStops = listOf(
                HistoricalCityStopInput(krakowCityId, arrivalOn = java.time.LocalDate.of(2026, 5, 1), departureOn = java.time.LocalDate.of(2026, 5, 1)),
                HistoricalCityStopInput(frankfurtCityId, arrivalOn = java.time.LocalDate.of(2026, 5, 2), departureOn = java.time.LocalDate.of(2026, 5, 2))
            ),
            notes = null,
            travelMode = TravelMode.CAR
        )
        val recording = roadTripService.startRecording(demoUser, "Local drive", null, TravelMode.CAR)
        val now = Instant.now()
        roadTripService.appendTrackPoints(
            demoUser,
            recording.id,
            listOf(
                io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 0L, now, 50.0614, 19.9366, 5.0),
                io.tripventory.roadtrips.application.TrackPointInput(UUID.randomUUID(), 1L, now.plusSeconds(30), 50.0714, 19.9366, 5.0)
            )
        )

        // Verify UTC 2027: boundary flight (2026-12-31T23:30Z) is in allTime, NOT thisYear
        val utcJson = mapper.readTree(get("/api/v1/dashboard/summary?timeZone=UTC&year=2027").body())
        assertEquals(2027, utcJson["referenceYear"].asInt())
        assertEquals("UTC", utcJson["timeZoneId"].asString())
        assertEquals(5, utcJson["totalFlights"].asInt())
        assertEquals(3, utcJson["completedFlights"].asInt())
        assertEquals(0, utcJson["plannedFlights"].asInt())
        assertEquals(1, utcJson["unconfirmedFlights"].asInt())
        assertEquals(1, utcJson["cancelledFlights"].asInt())
        assertEquals(krkFraKm + krkCdgKm, utcJson["airDistanceThisYearKm"].asDouble(), 0.05)
        assertEquals(krkFraKm + krkCdgKm + fraCdgKm, utcJson["airDistanceAllTimeKm"].asDouble(), 0.05)
        assertEquals(0, utcJson["flightsMissingDistanceThisYear"].asInt())
        assertEquals(0, utcJson["flightsMissingDistance"].asInt())
        assertFalse(utcJson["partialAirDistance"].asBoolean())
        assertEquals(2, utcJson["visitedPlaces"].asInt())
        assertEquals(countryCatalogService.progress(demoUser, null).visitedCount, utcJson["visitedCountries"].asInt())
        // Poland and Germany from the road trip stops, France from the last landing (a country is derived from stays after landing).
        assertEquals(3, utcJson["visitedCountries"].asInt())
        assertEquals(2, utcJson["totalRoadTrips"].asInt())
        assertEquals(1, utcJson["completedRoadTrips"].asInt())
        assertEquals(1, utcJson["activeRecordings"].asInt())
        assertTrue(utcJson["gpsRecordedRoadDistanceKm"].asDouble() in 1.0..1.2, "Expected ~1.11 km GPS track distance, got ${utcJson["gpsRecordedRoadDistanceKm"]}")

        // Verify Europe/Warsaw 2027: boundary flight (2027-01-01T00:30+01:00) IS included in airDistanceThisYearKm
        val warsawJson = mapper.readTree(get("/api/v1/dashboard/summary?timeZone=Europe/Warsaw&year=2027").body())
        assertEquals("Europe/Warsaw", warsawJson["timeZoneId"].asString())
        assertEquals(krkFraKm + krkCdgKm + fraCdgKm, warsawJson["airDistanceThisYearKm"].asDouble(), 0.05)
        assertEquals(krkFraKm + krkCdgKm + fraCdgKm, warsawJson["airDistanceAllTimeKm"].asDouble(), 0.05)

        // Stop GPS recording -> activeRecordings becomes 0, completedRoadTrips becomes 2
        roadTripService.stopRecording(demoUser, recording.id)
        val stoppedJson = mapper.readTree(get("/api/v1/dashboard/summary?timeZone=UTC&year=2027").body())
        assertEquals(0, stoppedJson["activeRecordings"].asInt())
        assertEquals(2, stoppedJson["completedRoadTrips"].asInt())

        // 6. Missing coordinates surface partialAirDistance without turning the rest of the response into an error
        val originalFraCoords = jdbc.query(
            "SELECT latitude, longitude FROM airport_detail WHERE geo_entity_id = ?",
            { rs, _ -> rs.getDouble("latitude") to rs.getDouble("longitude") },
            fraId
        ).single()
        try {
            jdbc.update("UPDATE airport_detail SET latitude = NULL, longitude = NULL WHERE geo_entity_id = ?", fraId)
            val partialJson = mapper.readTree(get("/api/v1/dashboard/summary?timeZone=UTC&year=2027").body())
            assertEquals(1, partialJson["flightsMissingDistanceThisYear"].asInt())
            assertEquals(2, partialJson["flightsMissingDistance"].asInt())
            assertTrue(partialJson["partialAirDistance"].asBoolean())
            assertEquals(krkCdgKm, partialJson["airDistanceThisYearKm"].asDouble(), 0.05)
            assertEquals(krkCdgKm, partialJson["airDistanceAllTimeKm"].asDouble(), 0.05)
        } finally {
            jdbc.update(
                "UPDATE airport_detail SET latitude = ?, longitude = ? WHERE geo_entity_id = ?",
                originalFraCoords.first, originalFraCoords.second, fraId
            )
        }

        // 7. Invalid query parameters return 400
        assertEquals(400, get("/api/v1/dashboard/summary?timeZone=Invalid/Zone").statusCode())
        assertEquals(400, get("/api/v1/dashboard/summary?year=1800").statusCode())
    }

    @Test
    fun `timed historical road trips cannot overlap flights but may happen during a layover`() {
        val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
        val fraId = UUID.fromString("30000000-0000-4000-8000-000000000002")
        val cdgId = UUID.fromString("30000000-0000-4000-8000-000000000003")
        val krakowCityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val frankfurtCityId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val day = java.time.LocalDate.of(2028, 1, 10)
        insertCompletedFlightDirectly(demoUser, krkId, fraId, Instant.parse("2028-01-10T08:00:00Z"), Instant.parse("2028-01-10T09:30:00Z"), "LAYOVER-1")
        insertCompletedFlightDirectly(demoUser, fraId, cdgId, Instant.parse("2028-01-10T13:00:00Z"), Instant.parse("2028-01-10T14:00:00Z"), "LAYOVER-2")
        fun trip(start: String, end: String, title: String) = roadTripService.createHistorical(
            userId = demoUser, title = title, startsOn = day, endsOn = day,
            cityStops = listOf(HistoricalCityStopInput(frankfurtCityId), HistoricalCityStopInput(krakowCityId)),
            notes = null, travelMode = TravelMode.CAR,
            startTime = java.time.LocalTime.parse(start), endTime = java.time.LocalTime.parse(end), timeZoneId = "UTC"
        )

        val layover = trip("10:00", "12:00", "During layover")
        assertEquals("UTC", layover.timeZoneId)
        trip("12:00", "12:45", "Second trip, same day")
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.ConflictException::class.java) { trip("09:00", "11:00", "Overlaps landing") }
        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.ConflictException::class.java) { trip("11:30", "12:30", "Overlaps other trip") }

        org.junit.jupiter.api.Assertions.assertThrows(io.tripventory.common.ConflictException::class.java) {
            roadTripService.updateHistorical(
                userId = demoUser, tripId = layover.id, title = "Moved", startsOn = day, endsOn = day,
                cityStops = listOf(HistoricalCityStopInput(frankfurtCityId)), notes = null, travelMode = TravelMode.CAR,
                startTime = java.time.LocalTime.of(12, 30), endTime = java.time.LocalTime.of(13, 30), timeZoneId = "UTC"
            )
        }
        // A date-only trip stays unchecked, as before.
        roadTripService.createHistorical(demoUser, "Date only", day, day, listOf(HistoricalCityStopInput(frankfurtCityId)), null, TravelMode.CAR)
    }

    @Test
    fun `a road trip name is optional and only a typed name is custom`() {
        val krakowCityId = UUID.fromString("20000000-0000-4000-8000-000000000001")
        val frankfurtCityId = UUID.fromString("20000000-0000-4000-8000-000000000002")
        val stops = listOf(HistoricalCityStopInput(krakowCityId), HistoricalCityStopInput(frankfurtCityId))
        val unnamed = roadTripService.createHistorical(demoUser, null, null, null, stops, null, TravelMode.TRAIN)
        assertEquals(false, unnamed.customTitle)
        assertEquals(unnamed.cityStops.size, 2)

        val named = roadTripService.updateHistorical(demoUser, unnamed.id, "Rail weekend", null, null, stops, null, TravelMode.TRAIN)
        assertEquals(true, named.customTitle)
        assertEquals("Rail weekend", named.title)

        val cleared = roadTripService.updateHistorical(demoUser, unnamed.id, "  ", null, null, stops.take(1), null, TravelMode.TRAIN)
        assertEquals(false, cleared.customTitle)
        org.junit.jupiter.api.Assertions.assertNotEquals("Rail weekend", cleared.title)

        val recording = roadTripService.startRecording(demoUser, null, null, TravelMode.BICYCLE)
        assertEquals(false, recording.customTitle)
        roadTripService.delete(demoUser, recording.id)
    }

    private fun insertCompletedFlightDirectly(
        userId: UUID,
        originAirportId: UUID,
        destinationAirportId: UUID,
        departure: Instant,
        arrival: Instant,
        candidateId: String
    ) {
        val activityId = UUID.randomUUID()
        jdbc.update(
            "INSERT INTO activity(id, user_id, activity_type, status, occupied_start_at, occupied_end_at) VALUES (?, ?, 'FLIGHT', 'COMPLETED', ?, ?)",
            activityId, userId, Timestamp.from(departure), Timestamp.from(arrival)
        )
        jdbc.update(
            """INSERT INTO flight_activity(
                 activity_id, user_id, provider_code, provider_candidate_id, flight_number,
                 origin_airport_id, destination_airport_id,
                 scheduled_departure_local, scheduled_departure_zone, scheduled_departure_offset, scheduled_departure_at,
                 scheduled_arrival_local, scheduled_arrival_zone, scheduled_arrival_offset, scheduled_arrival_at,
                 actual_departure_local, actual_departure_zone, actual_departure_offset, actual_departure_at,
                 actual_arrival_local, actual_arrival_zone, actual_arrival_offset, actual_arrival_at,
                 flight_status)
               VALUES (?, ?, 'TEST_FIXTURE', ?, 'TV900', ?, ?,
                       ?, 'UTC', '+00:00', ?, ?, 'UTC', '+00:00', ?,
                       ?, 'UTC', '+00:00', ?, ?, 'UTC', '+00:00', ?,
                       'COMPLETED')""".trimIndent(),
            activityId, userId, candidateId, originAirportId, destinationAirportId,
            java.time.LocalDateTime.ofInstant(departure, java.time.ZoneOffset.UTC), Timestamp.from(departure),
            java.time.LocalDateTime.ofInstant(arrival, java.time.ZoneOffset.UTC), Timestamp.from(arrival),
            java.time.LocalDateTime.ofInstant(departure, java.time.ZoneOffset.UTC), Timestamp.from(departure),
            java.time.LocalDateTime.ofInstant(arrival, java.time.ZoneOffset.UTC), Timestamp.from(arrival)
        )
    }

    private fun searchDemoFlight() = post(
        "/api/v1/flights/search",
        """{"originIata":"KRK","destinationIata":"FRA","departureDate":"2027-06-15"}"""
    )

    private fun selectDemoFlight() = post(
        "/api/v1/flights",
        """{"providerCode":"DEMO_FIXTURE","candidateId":"demo:TV1001:2027-06-15"}"""
    )

    private fun postPatch(path: String, body: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .method("PATCH", HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun objectMapperEscape(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""

    private fun get(path: String, languageTag: String? = null): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
        languageTag?.let { builder.header("Accept-Language", it) }
        return client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `undated historical road trip can be created and updated while GPS recordings cannot be overwritten via historical endpoint`() {
        val mapper = tools.jackson.databind.ObjectMapper()
        val parisId = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Paris'", UUID::class.java)
        val frankfurtId = jdbc.queryForObject("SELECT id FROM geo_entity WHERE entity_type = 'CITY' AND canonical_name = 'Frankfurt'", UUID::class.java)

        val created = post(
            "/api/v1/road-trips/historical",
            """{"cityStops":[{"geoEntityId":"$parisId"}],"travelMode":"TRAIN"}"""
        )
        assertEquals(201, created.statusCode(), created.body())
        val createdJson = mapper.readTree(created.body())
        val tripId = createdJson["id"].asString()
        assertEquals("Paris", createdJson["title"].asString())
        assertTrue(createdJson.path("startsOn").isAbsent())
        assertTrue(createdJson.path("endsOn").isAbsent())

        val updated = put(
            "/api/v1/road-trips/$tripId/historical",
            """{"startsOn":"2026-07-01","endsOn":"2026-07-02","cityStops":[{"geoEntityId":"$parisId"},{"geoEntityId":"$frankfurtId"}],"travelMode":"FERRY"}"""
        )
        assertEquals(200, updated.statusCode(), updated.body())
        val updatedJson = mapper.readTree(updated.body())
        assertEquals("Paris → Frankfurt", updatedJson["title"].asString())
        assertEquals("2026-07-01", updatedJson["startsOn"].asString())
        assertEquals("FERRY", updatedJson["travelMode"].asString())

        val gpsStart = post("/api/v1/road-trips/recordings", """{"title":"Live drive","travelMode":"CAR"}""")
        assertEquals(201, gpsStart.statusCode(), gpsStart.body())
        val gpsId = mapper.readTree(gpsStart.body())["id"].asString()
        val hijack = put(
            "/api/v1/road-trips/$gpsId/historical",
            """{"cityStops":[{"geoEntityId":"$parisId"}],"travelMode":"CAR"}"""
        )
        assertEquals(400, hijack.statusCode(), hijack.body())
    }

    private fun put(path: String, body: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    private fun post(path: String, body: String): HttpResponse<String> = client.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .timeout(Duration.ofSeconds(10))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString()
    )

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun databaseProperties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.airports.snapshot-cache-seconds") { "0" } // tests change airports directly
        }
    }

    /** The API omits null fields, so "no value" is either a JSON null or a missing node. */
    private fun tools.jackson.databind.JsonNode.isAbsent() = isNull || isMissingNode
}
