package io.tripventory.e2e

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.condition.EnabledIfSystemProperty
import org.junit.jupiter.api.parallel.Isolated
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Real local backend and PostGIS: prove resets and reads cannot cross fixture accounts. */
@Tag("smoke")
@Isolated
@EnabledIfSystemProperty(named = "tripventory.e2e.workers", matches = "2")
class LocalE2EWorkerIsolationTest {
    @Test
    fun distinctOriginsKeepHistoryAndResetsIsolated() {
        E2eFixtureSlots().verifyBackend()
        val first = "http://127.0.0.1:8080"
        val second = "http://localhost:8080"
        val backend = System.getProperty("tripventory.backend.baseUrl", "http://127.0.0.1:8081")
        HttpClient.newHttpClient().use { client ->
            fun request(path: String, origin: String?, body: String? = null, post: Boolean = false): HttpResponse<String> {
                val builder = HttpRequest.newBuilder(URI.create("$backend$path")).timeout(Duration.ofSeconds(15))
                if (origin != null) builder.header("Origin", origin)
                if (body != null) builder.header("Content-Type", "application/json")
                if (post) builder.POST(if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body))
                else builder.GET()
                return client.send(builder.build(), HttpResponse.BodyHandlers.ofString())
            }
            fun reset(origin: String) {
                val response = request("/__test/reset", origin, post = true)
                assertEquals(204, response.statusCode(), response.body())
            }
            fun seed(origin: String, number: String) {
                val body = """{"clientMutationId":"${UUID.randomUUID()}","flight":{"flightNumber":"$number","originIata":"KRK","destinationIata":"FRA","departure":{"localDateTime":"2020-05-01T08:00"},"arrival":{"localDateTime":"2020-05-01T09:40"},"status":"COMPLETED","timePrecision":"EXACT_INSTANT"}}"""
                val response = request("/api/v1/flights/manual", origin, body, post = true)
                assertEquals(201, response.statusCode(), response.body())
            }
            fun flights(origin: String): String {
                val response = request("/api/v1/flights", origin)
                assertEquals(200, response.statusCode(), response.body())
                return response.body()
            }
            try {
                reset(first)
                reset(second)
                seed(first, "LH1363")
                seed(second, "AF1234")
                assertTrue(flights(first).contains("LH1363"))
                assertFalse(flights(first).contains("AF1234"))
                assertTrue(flights(second).contains("AF1234"))
                assertFalse(flights(second).contains("LH1363"))
                reset(first)
                assertFalse(flights(first).contains("LH1363"))
                assertTrue(flights(second).contains("AF1234"))
                assertEquals(401, request("/api/v1/flights", null).statusCode())
            } finally {
                reset(first)
                reset(second)
            }
        }
    }

    @Test
    fun fixtureLeasesAreBoundedAndReusable() {
        val slots = E2eFixtureSlots()
        slots.acquire().use { first ->
            slots.acquire().use { second ->
                assertFalse(first.origin == second.origin)
                kotlin.test.assertFailsWith<IllegalStateException> { slots.acquire() }
            }
            slots.acquire().use { next -> assertFalse(first.origin == next.origin) }
        }
        slots.acquire().use { first ->
            slots.acquire().use { second -> assertFalse(first.origin == second.origin) }
        }
    }
}
