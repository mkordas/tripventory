package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlightProviderTimesTest {
    @Test
    fun refreshOnlySendsSavedIdToAuthenticatedEndpoint() = runTest {
        val engine = MockEngine { request ->
            assertEquals(HttpMethod.Post, request.method)
            assertEquals("/api/v1/flights/example/detail-times", request.url.encodedPath)
            assertEquals("Bearer SYNTH", request.headers[HttpHeaders.Authorization])
            respond(
                """{"scheduledDeparture":"2024-01-03T00:05","runwayDeparture":"2024-01-03T00:42"}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorFlightApi(http, "https://api.example.test", AccessTokenProvider { "SYNTH" })
            val result = api.refreshDetailTimes("example")
            assertEquals("2024-01-03T00:05", result.scheduledDeparture)
            assertNull(result.runwayArrival)
            assertEquals("2024-01-03 00:42 → —", providerTimePair(result.runwayDeparture, result.runwayArrival))
        } finally {
            http.close()
        }
    }
}
