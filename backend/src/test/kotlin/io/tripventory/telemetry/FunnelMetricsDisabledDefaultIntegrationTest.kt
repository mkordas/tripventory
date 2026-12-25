package io.tripventory.telemetry

import io.tripventory.backend.TripventoryApplication
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FunnelMetricsDisabledDefaultIntegrationTest {

    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    private val http: HttpClient = HttpClient.newHttpClient()

    @Test
    fun `funnel ingestion is disabled by default and returns 404 with no-store and zero stored rows`() {
        val response = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/telemetry/funnels"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"event":"onboarding_shown"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(404, response.statusCode())
        assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
        val rows = jdbc.queryForObject("SELECT COUNT(*) FROM funnel_counter", Long::class.java)
        assertEquals(0L, rows)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_funnel_disabled_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("tripventory.security.google.allowed-audiences") { "synth-test-client-id.apps.googleusercontent.com" }
        }
    }
}
