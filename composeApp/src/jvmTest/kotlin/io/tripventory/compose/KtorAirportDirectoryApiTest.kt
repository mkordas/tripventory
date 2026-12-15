package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class KtorAirportDirectoryApiTest {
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
