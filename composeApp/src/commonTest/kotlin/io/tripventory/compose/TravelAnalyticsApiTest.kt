package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals

class TravelAnalyticsApiTest {
    @Test
    fun analyticsReadsPreservePeriodAndCursor() = runTest {
        val engine = MockEngine { req ->
            assertEquals("2023", req.url.parameters["year"])
            if (!req.url.encodedPath.endsWith("/items")) assertEquals("true", req.url.parameters["compare"])
            val body = when (req.url.encodedPath) {
                "/api/v1/dashboard/analytics" -> """{
                    "period":{"kind":"YEAR","from":"2023-01-01","to":"2023-12-31"},
                    "byYear":[],"recordsStart":null,"kinds":[],"continents":{"inPeriod":0,"new":0},"comparison":null,
                    "flights":{"count":0,"dateOnly":0,"monthOnly":0,"yearOnly":0,"possible":0,"distanceKm":0,
                    "distanceCoverage":{"state":"COMPLETE","missingCount":0},"minutesInAir":0,
                    "minutesCoverage":{"state":"COMPLETE","missingCount":0},"possibleDuplicates":0}}"""
                "/api/v1/dashboard/analytics/items" -> {
                    assertEquals("FLIGHT", req.url.parameters["kind"])
                    assertEquals("POSSIBLE", req.url.parameters["status"])
                    assertEquals("a|b+c", req.url.parameters["cursor"])
                    assertEquals("7", req.url.parameters["limit"])
                    """{"items":[],"nextCursor":null}"""
                }
                else -> error("Unexpected path")
            }
            respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(Json) } }
        val api = KtorTravelDataApi(client, "https://api.example.test")
        val query = TravelAnalyticsPeriodRequest(year = 2023)
        assertEquals("YEAR", api.travelAnalytics(query, compare = true).period.kind)
        assertEquals(0, api.travelAnalyticsItems(query, "FLIGHT", "POSSIBLE", "a|b+c", 7).items.size)
        client.close()
    }

    @Test
    fun loadWrappedAnnualInputMakesOneReadAndMapsAggregate() = runTest {
        var analyticsCalls = 0
        val engine = MockEngine { req ->
            assertEquals("/api/v1/dashboard/analytics", req.url.encodedPath)
            assertEquals("2025", req.url.parameters["year"])
            assertEquals("true", req.url.parameters["compare"])
            analyticsCalls += 1
            respond(
                """{
                    "period":{"kind":"YEAR","from":"2025-01-01","to":"2025-12-31"},
                    "byYear":[],
                    "recordsStart":"2025-03-04",
                    "kinds":[
                        {"kind":"COUNTRY","inPeriod":9,"new":4,"revisited":5,"firstUnknown":0,"possible":0,"undatedOnly":0},
                        {"kind":"AIRPORT","inPeriod":6,"new":3,"revisited":3,"firstUnknown":0,"possible":0,"undatedOnly":0},
                        {"kind":"CITY","inPeriod":2,"new":2,"revisited":0,"firstUnknown":0,"possible":0,"undatedOnly":0},
                        {"kind":"UNESCO","inPeriod":1,"new":1,"revisited":0,"firstUnknown":0,"possible":0,"undatedOnly":0},
                        {"kind":"SIGHT","inPeriod":0,"new":0,"revisited":0,"firstUnknown":0,"possible":0,"undatedOnly":0}
                    ],
                    "continents":{"inPeriod":2,"new":1},
                    "comparison":null,
                    "flights":{"count":5,"dateOnly":2,"monthOnly":1,"yearOnly":0,"possible":0,"distanceKm":12400,
                    "distanceCoverage":{"state":"COMPLETE","missingCount":0},"minutesInAir":640,
                    "minutesCoverage":{"state":"PARTIAL","missingCount":3},"possibleDuplicates":0}
                }""",
                headers = headersOf(HttpHeaders.ContentType, "application/json")
            )
        }
        val client = HttpClient(engine) { install(ContentNegotiation) { json(Json) } }
        val api = KtorTravelDataApi(client, "https://api.example.test")
        val annual = io.tripventory.compose.wrapped.loadWrappedAnnualInput(api, 2025)
        assertEquals(1, analyticsCalls)
        assertEquals(9, annual?.countries)
        assertEquals(4, annual?.newCountries)
        assertEquals(5, annual?.flights)
        assertEquals(2, annual?.dateOnlyFlights)
        assertEquals(1, annual?.monthOnlyFlights)
        assertEquals(3, annual?.newAirports)
        assertEquals(2, annual?.newCities)
        assertEquals(1, annual?.newUnesco)
        assertEquals(1, annual?.newContinents)
        assertEquals("2025-03-04", annual?.recordsStart)
        assertEquals(io.tripventory.shared.domain.wrapped.WrappedCoverageState.PARTIAL, annual?.minutesCoverage?.state)
        client.close()
    }
}
