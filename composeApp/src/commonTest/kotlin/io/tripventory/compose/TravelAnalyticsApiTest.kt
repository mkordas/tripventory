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
}
