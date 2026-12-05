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
                        "timeZoneId": "Europe/Warsaw"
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
            assertEquals(240, profile.weather?.windDirectionDegrees)
            assertEquals("LOW", profile.flightBoard?.delayIndex?.level)
            assertEquals("LO3902", profile.flightBoard?.departures?.single()?.flightNumber)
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
