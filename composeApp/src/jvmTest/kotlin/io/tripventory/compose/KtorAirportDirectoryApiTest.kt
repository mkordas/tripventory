package io.tripventory.compose

import io.tripventory.shared.api.BoardRadarDto
import io.tripventory.shared.flight.journey.PositionSource
import kotlin.time.Instant
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import io.tripventory.compose.flight.journey.JourneyCameraMode
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import io.tripventory.shared.api.FlightJourneyAirportDto

class KtorAirportDirectoryApiTest {
    @Test
    fun `board admission never replays on reconnect resume or same revision`() {
        val gate = ExplicitBoardRequestGate()
        assertTrue(gate.consume(0, true, true, false))
        assertFalse(gate.consume(0, true, false, false))
        assertFalse(gate.consume(0, true, true, false))
        assertFalse(gate.consume(1, true, true, true))
        assertFalse(gate.consume(1, true, true, false))
        assertFalse(gate.consume(2, true, false, false))
        assertFalse(gate.consume(2, true, true, false))
        assertTrue(gate.consume(3, true, true, false))
    }

    @Test
    fun `unknown diverted arrival drops planned map endpoint and malformed local times`() {
        val endpoint = FlightJourneyAirportDto("WAW", "Warsaw", "Warsaw", 52.0, 21.0, "Europe/Warsaw")
        val route = BoardRadarDto(destination = endpoint, status = "DIVERTED")
        assertNull(route.mapDestination(true))
        assertNull(route.copy(diversion = "ZZZ", arrivalLocal = "2026-12-05T09:00", arrivalGate = "A1").arrivalCode("WAW", true))
        assertEquals("WAW", route.copy(actualDestination = endpoint).arrivalCode("OLD", true))
        assertEquals("WAW", route.arrivalCode("WAW", false))
        assertEquals(endpoint, route.mapDestination(false))
        assertEquals(endpoint, route.copy(actualDestination = endpoint).mapDestination(true))
        assertEquals("01:45", boardTime("2026-12-23 01:45+01:00"))
        assertEquals("09:00", boardTime("2026-12-05T09:00:00"))
        for (invalid in listOf("nonsense", "2026-02-31T12:00", "2026-12-05T25:00", "2026-12-05T10:00:99")) assertNull(boardTime(invalid))
    }

    @Test
    fun `held token cannot send a retired board or radar and owner switch is fenced`() = runBlocking {
        val originalOffline = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        try {
            for (scenario in listOf("board-close", "radar-background", "radar-owner", "board-offline")) {
                var requests = 0
                var current = true
                var owner = GoogleAccount("owner-a", null, null)
                val entered = CompletableDeferred<Unit>()
                val release = CompletableDeferred<Unit>()
                val auth = object : GoogleAuthProvider {
                    override suspend fun restoreSession() = owner
                    override suspend fun signIn(languageTag: String) = owner
                    override suspend fun signOut() = Unit
                    override fun currentAccountOrNull() = owner
                    override suspend fun accessTokenOrNull(): String {
                        entered.complete(Unit)
                        release.await()
                        return "fixture-token"
                    }
                }
                val client = testClient(MockEngine {
                    requests++
                    error("Retired board request must not reach HTTP")
                })
                try {
                    val api = KtorAirportDirectoryApi(client, "https://api.example.test", accessTokens = auth)
                    val response = async {
                        runCatching {
                            if (scenario.startsWith("board")) api.airportBoardGuarded("KRK", "krk-id", expectedOwner = "owner-a") { current }
                            else api.boardRadarGuarded("KRK", "FRA", "LO9001", null, automatic = true, expectedOwner = "owner-a") { current }
                        }
                    }
                    entered.await()
                    when (scenario) {
                        "radar-owner" -> owner = GoogleAccount("owner-b", null, null)
                        "board-offline" -> OfflineMode.disconnected.value = true
                        else -> current = false
                    }
                    release.complete(Unit)
                    assertTrue(response.await().exceptionOrNull() is CancellationException, scenario)
                    assertEquals(0, requests, scenario)
                    if (scenario == "radar-owner") {
                        // A retained old UI may call after the new subject is already installed.
                        assertFailsWith<CancellationException> {
                            api.airportBoardGuarded("KRK", "krk-id", expectedOwner = "owner-a") { true }
                        }
                        assertEquals(0, requests)
                    }
                } finally {
                    OfflineMode.disconnected.value = false
                    client.close()
                }
            }
        } finally { OfflineMode.disconnected.value = originalOffline }
    }

    @Test
    fun `automatic follow checks current mode provider flag and terminal state`() {
        val current = BoardRadarDto(status = "EnRoute", automaticRefresh = true)
        assertTrue(current.allowsAutomatic(JourneyCameraMode.FOLLOW_AIRCRAFT, false, null))
        assertFalse(current.allowsAutomatic(JourneyCameraMode.FIT_ROUTE, false, null))
        assertFalse(current.allowsAutomatic(JourneyCameraMode.FREE_EXPLORE, false, null))
        assertFalse(current.allowsAutomatic(JourneyCameraMode.FOLLOW_AIRCRAFT, true, null))
        assertFalse(current.copy(automaticRefresh = false).allowsAutomatic(JourneyCameraMode.FOLLOW_AIRCRAFT, false, null))
        assertFalse(current.copy(status = "Landed").allowsAutomatic(JourneyCameraMode.FOLLOW_AIRCRAFT, false, null))
    }

    @Test
    fun `explicit board uses exact airport identity and no-content is unavailable not empty`() = runBlocking {
        var requests = 0
        val client = testClient(MockEngine { request ->
            requests++
            assertEquals("/api/v1/airports/KRK/board", request.url.encodedPath)
            assertEquals("krk-id", request.url.parameters["airportId"])
            if (requests == 1) respond("", HttpStatusCode.NoContent)
            else respond("""{"sourceCode":"Fixture","refreshedAt":"2026-12-05T10:00:00Z"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val api = KtorAirportDirectoryApi(client, "https://api.example.test")
            assertNull(api.airportBoard("KRK", "krk-id"))
            assertTrue(api.airportBoard("KRK", "krk-id")!!.departures.isEmpty())
            assertEquals(2, requests)
        } finally { client.close() }
    }

    @Test
    fun `automatic radar request is explicit in the transport`() = runBlocking {
        val client = testClient(MockEngine { request ->
            assertEquals("true", request.url.parameters["automatic"])
            respond("{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            KtorAirportDirectoryApi(client, "https://api.example.test").boardRadar("BCN", "WAW", "LO9001",
                "2026-12-22 22:00Z", automatic = true)
        } finally { client.close() }
    }

    @Test
    fun `board radar uses departure identity for an inbound overnight flight`() = runBlocking {
        val client = testClient(MockEngine { request ->
            assertEquals("/api/v1/airports/board/radar", request.url.encodedPath)
            assertEquals("WAW", request.url.parameters["destination"])
            assertEquals("BCN", request.url.parameters["origin"])
            assertEquals("LO9001", request.url.parameters["number"])
            assertEquals("2026-12-22 22:00Z", request.url.parameters["departure"])
            respond("""{"status":"Expected","arrivalLocal":"2026-12-23 01:45+01:00"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"))
        })
        try {
            val result = KtorAirportDirectoryApi(client, "https://api.example.test")
                .boardRadar("BCN", "WAW", "LO9001", "2026-12-22 22:00Z")
            assertEquals("airport.board_expected", boardStatusKey(result.status))
            assertEquals("01:45", boardTime(result.arrivalLocal))
        } finally {
            client.close()
        }
    }

    @Test
    fun `radar never presents stale missing invalid or future measurements as live`() {
        val point = BoardRadarDto(latitude = 52.0, longitude = 21.0, observedAt = "2026-12-22T10:00:00Z")
        val now = Instant.parse("2026-12-22T10:05:00Z")
        assertEquals(PositionSource.LIVE_OBSERVED, point.positionSourceAt(now))
        assertEquals(PositionSource.LAST_KNOWN, point.positionSourceAt(Instant.parse("2026-12-22T10:05:01Z")))
        assertEquals(PositionSource.UNAVAILABLE, point.copy(observedAt = null).positionSourceAt(now))
        assertEquals(PositionSource.UNAVAILABLE, point.copy(latitude = 91.0).positionSourceAt(now))
        assertEquals(PositionSource.UNAVAILABLE, point.copy(observedAt = "2026-12-23T00:00:00Z").positionSourceAt(now))
    }

    @Test
    fun `searchDirectory sends query, limit and Accept-Language and decodes IATA-less airports`() = runBlocking {
        var path = ""
        var query: String? = null
        var limit: String? = null
        var acceptLanguage: String? = null
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            query = request.url.parameters["query"]
            limit = request.url.parameters["limit"]
            acceptLanguage = request.headers[HttpHeaders.AcceptLanguage]
            respond(
                content = """
                    [
                      {
                        "geoEntityId": "entity-1",
                        "sourceIdent": "PL-0001",
                        "icaoCode": "EPKP",
                        "name": "Pobiednik Wielki",
                        "cityName": "Kraków",
                        "countryName": "Polska",
                        "lifecycleStatus": "ACTIVE"
                      }
                    ]
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val results = KtorAirportDirectoryApi(client, "https://api.tripventory.test", languageTag = "pl")
                .searchDirectory("Pobiednik", limit = 10)

            assertEquals("/api/v1/airports/directory", path)
            assertEquals("Pobiednik", query)
            assertEquals("10", limit)
            assertEquals("pl", acceptLanguage)
            assertEquals("EPKP", results.single().lookupIdentifier)
            assertEquals("PL-0001", results.single().sourceIdent)
            assertNull(results.single().iataCode)
            assertNull(results.single().countryFlag) // older responses remain compatible
        } finally {
            client.close()
        }
    }

    @Test
    fun `airportProfile decodes weather, flightBoard, delayIndex and nullable fields`() = runBlocking {
        var path = ""
        val engine = MockEngine { request ->
            path = request.url.encodedPath
            respond(
                content = """
                    {
                      "airport": {
                        "geoEntityId": "krk-id",
                        "sourceIdent": "EPKK",
                        "iataCode": "KRK",
                        "icaoCode": "EPKK",
                        "name": "Kraków Airport",
                        "lifecycleStatus": "ACTIVE",
                        "timeZoneId": "Europe/Warsaw",
                        "countryFlag": {"geoEntityId":"pol-id","name":"Poland","mapKey":"POL","isoAlpha2":"PL","flagEmoji":"🇵🇱"}
                      },
                      "mapUrl": "https://www.openstreetmap.org/?mlat=50.0777&mlon=19.7848#map=12/50.0777/19.7848",
                      "weather": {
                        "sourceCode": "NOAA_AWC",
                        "temperatureC": 5.0,
                        "windDirectionDegrees": 240,
                        "windSpeedKnots": 10,
                        "flightCategory": "VFR"
                      },
                      "flightBoard": {
                        "sourceCode": "AERODATABOX",
                        "refreshedAt": "2026-12-05T12:00:00Z",
                        "departures": [
                          {
                            "flightNumber": "LO3902",
                            "direction": "DEPARTURE",
                            "otherAirportCode": "WAW",
                            "scheduledTimeLocal": "2026-12-05T13:00",
                            "status": "On Time"
                          }
                        ],
                        "arrivals": [],
                        "delayIndex": {
                          "level": "LOW",
                          "disruptedPercentage": 0,
                          "disruptedFlights": 0,
                          "totalFlights": 1,
                          "methodology": "Current provider board window only."
                        }
                      }
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = testClient(engine)
        try {
            val profile = KtorAirportDirectoryApi(client, "https://api.tripventory.test").airportProfile("KRK")
            assertEquals("/api/v1/airports/KRK", path)
            assertEquals("KRK", profile.airport.iataCode)
            assertEquals("🇵🇱", profile.airport.countryFlag?.flagEmoji)
            assertEquals("POL", profile.airport.countryFlag?.mapKey)
            assertEquals(240, profile.weather?.windDirectionDegrees)
            assertEquals("LOW", profile.flightBoard?.delayIndex?.level)
            assertEquals("LO3902", profile.flightBoard?.departures?.single()?.flightNumber)
        } finally {
            client.close()
        }
    }

    @Test
    fun `airportConnections and connection flights call the scoped endpoints and decode`() = runBlocking {
        val paths = mutableListOf<String>()
        val engine = MockEngine { request ->
            paths += request.url.encodedPath + "?" + request.url.encodedQuery
            val body = if (request.url.encodedPath.endsWith("/flights")) {
                """{"items":[{"flightId":"f1","flightNumber":"LO281","direction":"OUTBOUND","status":"COMPLETED","originIata":"WAW","destinationIata":"LHR","effectiveDepartureDateLocal":"2025-03-01"}],"page":1,"pageSize":20,"totalCount":21,"hasNext":false}"""
            } else {
                """{"airportId":"a1","neighbors":[{"otherAirportId":"b1","otherIataCode":"LHR","outboundCount":2,"inboundCount":1},{"otherAirportId":"b2","otherIataCode":"CDG","outboundCount":1}],"remainingDistinct":3,"unknownEndpointFlights":1}"""
            }
            respond(body, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = testClient(engine)
        try {
            val api = KtorAirportDirectoryApi(client, "https://api.tripventory.test")
            val connections = api.airportConnections("a1")
            assertEquals(3, connections.neighbors[0].totalCount)
            assertEquals(0, connections.neighbors[1].inboundCount) // zero counts are omitted by the server
            assertEquals(3, connections.remainingDistinct)
            val page = api.airportConnectionFlights("a1", "b1", page = 1, size = 20)
            assertEquals("LO281", page.items.single().flightNumber)
            assertEquals(listOf("/api/v1/airports/a1/connections?", "/api/v1/airports/a1/connections/b1/flights?page=1&size=20"), paths)
        } finally {
            client.close()
        }
    }

    @Test
    fun `airportProfile maps API problem responses to ApiCallException`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """{"title":"Not Found","status":404,"detail":"Airport ZZZZ was not found in the Tripventory catalogue"}""",
                status = HttpStatusCode.NotFound,
                headers = headersOf(HttpHeaders.ContentType, "application/problem+json")
            )
        }
        val client = testClient(engine)
        try {
            val error = assertFailsWith<ApiCallException> {
                KtorAirportDirectoryApi(client, "https://api.tripventory.test").airportProfile("ZZZZ")
            }
            assertEquals(404, error.statusCode)
            assertEquals("Airport ZZZZ was not found in the Tripventory catalogue", error.message)
        } finally {
            client.close()
        }
    }

    private fun testClient(engine: MockEngine) = HttpClient(engine) {
        expectSuccess = true
        install(ContentNegotiation) {
            json(Json {
                ignoreUnknownKeys = true
                explicitNulls = false
            })
        }
    }
}
