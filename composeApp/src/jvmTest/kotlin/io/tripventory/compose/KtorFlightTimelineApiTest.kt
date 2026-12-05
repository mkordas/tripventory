package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KtorFlightTimelineApiTest {
    @Test
    fun `flightTimeline sends pagination and filter query parameters and decodes provenance`() = runBlocking {
        var capturedPath = ""
        var capturedQuery = mapOf<String, String?>()
        var capturedAuth: String? = null
        var capturedLang: String? = null

        val engine = MockEngine { request ->
            capturedPath = request.url.encodedPath
            capturedQuery = mapOf(
                "page" to request.url.parameters["page"],
                "size" to request.url.parameters["size"],
                "year" to request.url.parameters["year"],
                "timeZone" to request.url.parameters["timeZone"],
                "airline" to request.url.parameters["airline"],
                "airport" to request.url.parameters["airport"],
                "status" to request.url.parameters["status"]
            )
            capturedAuth = request.headers[HttpHeaders.Authorization]
            capturedLang = request.headers[HttpHeaders.AcceptLanguage]

            respond(
                content = """
                    {
                      "items": [
                        {
                          "id": "flight-1",
                          "status": "DIVERTED",
                          "flightNumber": "LO381",
                          "marketingCarrierCode": "LO",
                          "operatingCarrierCode": "LO",
                          "originIata": "KRK",
                          "destinationIata": "FRA",
                          "actualDestinationIata": "MUC",
                          "scheduledDeparture": {
                            "localDateTime": "2026-12-31T23:30:00",
                            "timeZoneId": "America/New_York",
                            "utcOffset": "-05:00",
                            "instantUtc": "2027-01-01T04:30:00Z"
                          },
                          "scheduledArrival": {
                            "localDateTime": "2027-01-01T12:00:00",
                            "timeZoneId": "Europe/Berlin",
                            "utcOffset": "+01:00",
                            "instantUtc": "2027-01-01T11:00:00Z"
                          },
                          "effectiveDepartureDateLocal": "2026-12-31",
                          "provenance": {
                            "scheduleSource": "CSV_IMPORT",
                            "dataQualityLabel": "PERSISTED_SCHEDULE_CANDIDATE",
                            "actualDestinationSource": "MANUAL_USER"
                          },
                          "createdAt": "2026-12-30T10:00:00Z",
                          "rowVersion": 2
                        }
                      ],
                      "page": 1,
                      "pageSize": 10,
                      "totalCount": 11,
                      "hasNext": false,
                      "timeZoneId": "America/New_York",
                      "availableYears": [2026],
                      "availableAirlines": ["LO"],
                      "availableAirports": ["FRA", "KRK", "MUC"]
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }

        val client = HttpClient(engine) {
            expectSuccess = true
            install(ContentNegotiation) {
                json(Json { ignoreUnknownKeys = true; explicitNulls = false })
            }
        }

        val api = KtorFlightApi(
            http = client,
            baseUrl = "https://api.tripventory.test",
            accessTokens = AccessTokenProvider { "session-token" },
            languageTag = "pl"
        )

        val result = api.flightTimeline(
            page = 1,
            size = 10,
            year = 2026,
            timeZoneId = "America/New_York",
            airline = "LO",
            airport = "KRK",
            status = "DIVERTED"
        )

        assertEquals("/api/v1/flights/timeline", capturedPath)
        assertEquals("1", capturedQuery["page"])
        assertEquals("10", capturedQuery["size"])
        assertEquals("2026", capturedQuery["year"])
        assertEquals("America/New_York", capturedQuery["timeZone"])
        assertEquals("LO", capturedQuery["airline"])
        assertEquals("KRK", capturedQuery["airport"])
        assertEquals("DIVERTED", capturedQuery["status"])
        assertEquals("Bearer session-token", capturedAuth)
        assertEquals("pl", capturedLang)

        assertEquals(1, result.items.size)
        val entry = result.items.single()
        assertEquals("MUC", entry.actualDestinationIata)
        assertEquals("CSV_IMPORT", entry.provenance.scheduleSource)
        assertEquals("MANUAL_USER", entry.provenance.actualDestinationSource)
        assertTrue(result.availableAirports.contains("MUC"))
    }
}
