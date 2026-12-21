package io.tripventory.backend.abuse

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
class PublicSnapshotRateLimitIntegrationTest {
    @LocalServerPort private var port: Int = 0
    private val http = HttpClient.newHttpClient()

    @Test
    fun `public snapshot reads return 429 with Retry-After when the per-IP bucket is exhausted`() {
        val url = "http://localhost:$port/api/v1/public/snapshots/missing-token"
        var saw429 = false
        repeat(5) {
            val response = http.send(HttpRequest.newBuilder(URI.create(url)).GET().build(), HttpResponse.BodyHandlers.ofString())
            if (response.statusCode() == 429) {
                saw429 = true
                assertTrue(response.headers().firstValue("Retry-After").orElse("").toLong() >= 1)
                assertTrue(response.body().contains("too_many_requests"))
            }
        }
        assertEquals(true, saw429)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_snapshot_rate_limit_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.abuse-limits.public-snapshots.capacity") { 2 }
            registry.add("tripventory.abuse-limits.public-snapshots.refill-per-minute") { 1 }
        }
    }
}