package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.MarginaliaAvailability
import io.tripventory.shared.domain.wrapped.WrappedRange
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class KtorMarginaliaTest {
    @Test fun freshAuthenticatedRequestPerAccountAndPeriod() = runTest {
        var account = "SYNTH-A"
        var calls = 0
        val engine = MockEngine { req ->
            assertEquals("GET", req.method.value)
            assertEquals("/api/v1/achievements/marginalia", req.url.encodedPath)
            assertEquals("Bearer $account", req.headers[HttpHeaders.Authorization])
            assertEquals("pl-PL", req.headers[HttpHeaders.AcceptLanguage])
            if (calls++ == 0) assertEquals(emptySet(), req.url.parameters.names()) else {
                assertEquals("2024-12-31", req.url.parameters["from"])
                assertEquals("2025-01-01", req.url.parameters["to"])
            }
            respond(
                """{"availability":"EMPTY","asOf":"2025-01-01","facts":[],"coverage":{"eligibleFlights":0,
                "resolvedFlights":0,"timedFlights":0,"airports":0,"airportsWithCountry":0,
                "airportsWithIsland":0,"airportsWithCityAndContinent":0}}""",
                headers = headersOf(HttpHeaders.ContentType, "application/json"),
            )
        }
        val http = HttpClient(engine) { install(ContentNegotiation) { json() } }
        try {
            val api = KtorTravelDataApi(http, "https://api.example.test", AccessTokenProvider { account }, "pl-PL")
            assertEquals(MarginaliaAvailability.EMPTY, api.marginalia().availability)
            val range = requireNotNull(WrappedRange.parse("2024-12-31", "2025-01-01"))
            api.marginalia(range)
            account = "SYNTH-B"
            api.marginalia(range)
            assertEquals(3, calls)
        } finally {
            http.close()
        }
    }
}
