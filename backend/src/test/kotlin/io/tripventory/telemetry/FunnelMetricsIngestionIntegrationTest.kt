package io.tripventory.telemetry

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.backend.TripventoryApplication
import io.tripventory.telemetry.application.FunnelTelemetryService
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.MethodOrderer
import org.junit.jupiter.api.Order
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestMethodOrder
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class FunnelMetricsIngestionIntegrationTest {

    @LocalServerPort
    private var port: Int = 0

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var meterRegistry: MeterRegistry

    @Autowired
    private lateinit var funnelService: FunnelTelemetryService

    private val http: HttpClient = HttpClient.newBuilder()
        .followRedirects(HttpClient.Redirect.NEVER)
        .build()

    @BeforeEach
    fun cleanCounters() {
        jdbc.update("DELETE FROM funnel_counter")
        jdbc.update("DELETE FROM funnel_sealed_week")
        jdbc.update("DELETE FROM funnel_maintenance_state")
        funnelService.runDailyMaintenance()
    }

    private fun ingestUri(): URI = URI.create("http://localhost:$port/api/v1/telemetry/funnels")

    @Test
    @Order(1)
    fun `accepts strict allowlisted event with 204, no-store, no correlation id, and zero access logs`() {
        val accessLogger = LoggerFactory.getLogger("io.tripventory.access") as Logger
        val rootLogger = LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME) as Logger
        val accessAppender = ListAppender<ILoggingEvent>().apply { start() }
        val rootAppender = ListAppender<ILoggingEvent>().apply { start() }
        accessLogger.addAppender(accessAppender)
        rootLogger.addAppender(rootAppender)

        try {
            val response = http.send(
                HttpRequest.newBuilder(ingestUri())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"event":"feature_opened_explore"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(204, response.statusCode())
            assertEquals("", response.body())
            assertTrue(response.headers().firstValue("Cache-Control").orElse("").contains("no-store"))
            assertTrue(response.headers().firstValue("X-Request-Id").isEmpty)

            val count = jdbc.queryForObject(
                "SELECT count FROM funnel_counter WHERE period_type = 'DAY' AND event = 'feature_opened_explore'",
                Long::class.java,
            )
            assertEquals(1L, count)

            // No per-request access log line emitted for funnel telemetry.
            assertTrue(accessAppender.list.none { it.formattedMessage.contains("telemetry/funnels") })

            // Malicious rejected payload/header must never be echoed in response or logs.
            val sentinel = "SYNTH_SECRET_SENTINEL_999"
            val badResponse = http.send(
                HttpRequest.newBuilder(ingestUri())
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer $sentinel")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"event":"$sentinel"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(400, badResponse.statusCode())
            assertFalse(badResponse.body().contains(sentinel))
            assertTrue(rootAppender.list.none { it.formattedMessage.contains(sentinel) })

            // Operational Micrometer metrics contain only fixed outcome labels, never event names.
            val funnelMeters = meterRegistry.meters.filter { it.id.name == FunnelTelemetryService.METRIC_INGEST_OUTCOME }
            assertTrue(funnelMeters.isNotEmpty())
            funnelMeters.forEach { meter ->
                val tagKeys = meter.id.tags.map { it.key }.toSet()
                assertEquals(setOf("outcome"), tagKeys)
                assertFalse(meter.id.tags.any { it.value.contains("feature_opened") || it.value.contains(sentinel) })
            }
        } finally {
            accessLogger.detachAppender(accessAppender)
            rootLogger.detachAppender(rootAppender)
        }
    }

    @Test
    @Order(2)
    fun `rejects bad methods, unsolicited credentials, bad content type, compression, oversized, and schema violations`() {
        // 405 for GET
        val getResp = http.send(
            HttpRequest.newBuilder(ingestUri()).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(405, getResp.statusCode())
        assertEquals("POST", getResp.headers().firstValue("Allow").orElse(""))

        // 400 for unsolicited Cookie
        val cookieResp = http.send(
            HttpRequest.newBuilder(ingestUri())
                .header("Content-Type", "application/json")
                .header("Cookie", "tripventory_refresh=synth-cookie")
                .POST(HttpRequest.BodyPublishers.ofString("""{"event":"onboarding_shown"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(400, cookieResp.statusCode())

        // JDK HttpClient removes Proxy-Authorization on direct connections, even when present in
        // the request builder. Exercise the actual listener using an explicit HTTP/1.1 wire request.
        val body = """{"event":"onboarding_shown"}""".toByteArray(Charsets.US_ASCII)
        Socket("localhost", port).use { socket ->
            socket.soTimeout = 5_000
            val headers = listOf(
                "POST /api/v1/telemetry/funnels HTTP/1.1",
                "Host: localhost:$port",
                "Content-Type: application/json",
                "Proxy-Authorization: Basic synth-proxy-token",
                "Content-Length: ${body.size}",
                "Connection: close",
                "",
                "",
            ).joinToString("\r\n")
            socket.getOutputStream().apply {
                write(headers.toByteArray(Charsets.US_ASCII))
                write(body)
                flush()
            }
            val response = socket.getInputStream().bufferedReader(Charsets.US_ASCII)
            val status = requireNotNull(response.readLine())
            assertEquals("400", status.split(' ').getOrNull(1), status)
            val responseHeaders = generateSequence { response.readLine() }.takeWhile { it.isNotEmpty() }.toList()
            assertTrue(responseHeaders.any {
                it.substringBefore(':').equals("Cache-Control", ignoreCase = true) &&
                    it.substringAfter(':').contains("no-store")
            })
        }
        assertEquals(0L, jdbc.queryForObject("SELECT count(*) FROM funnel_counter", Long::class.java))

        // 415 for compressed body
        val gzipResp = http.send(
            HttpRequest.newBuilder(ingestUri())
                .header("Content-Type", "application/json")
                .header("Content-Encoding", "gzip")
                .POST(HttpRequest.BodyPublishers.ofString("""{"event":"onboarding_shown"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(415, gzipResp.statusCode())

        // 415 for text/plain
        val textResp = http.send(
            HttpRequest.newBuilder(ingestUri())
                .header("Content-Type", "text/plain")
                .POST(HttpRequest.BodyPublishers.ofString("""{"event":"onboarding_shown"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(415, textResp.statusCode())

        // 413 for oversized body > 256 bytes
        val bigBody = """{"event":"onboarding_shown","x":"${"a".repeat(300)}"}"""
        val bigResp = http.send(
            HttpRequest.newBuilder(ingestUri())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(bigBody))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(413, bigResp.statusCode())

        // 400 for duplicate keys, extra fields, and unapproved optional events
        for (badJson in listOf(
            """{"event":"onboarding_shown","event":"onboarding_shown"}""",
            """{"event":"onboarding_shown","extra":"1"}""",
            """{"event":"feature_share_created"}""",
            """{"event":"feature_opened_founder"}""",
            """{"event":"import_failed"}""",
        )) {
            val resp = http.send(
                HttpRequest.newBuilder(ingestUri())
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(badJson))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            assertEquals(400, resp.statusCode(), "Expected 400 for $badJson")
        }
    }

    @Test
    @Order(3)
    fun `CORS preflight allows approved origin without credentials and protected routes remain authenticated`() {
        val preflightApproved = http.send(
            HttpRequest.newBuilder(ingestUri())
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://app.example.test")
                .header("Access-Control-Request-Method", "POST")
                .header("Access-Control-Request-Headers", "Content-Type")
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(200, preflightApproved.statusCode())
        assertEquals("https://app.example.test", preflightApproved.headers().firstValue("Access-Control-Allow-Origin").orElse(""))
        assertTrue(preflightApproved.headers().firstValue("Access-Control-Allow-Credentials").isEmpty)

        val preflightUnapproved = http.send(
            HttpRequest.newBuilder(ingestUri())
                .method("OPTIONS", HttpRequest.BodyPublishers.noBody())
                .header("Origin", "https://evil.example.test")
                .header("Access-Control-Request-Method", "POST")
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(403, preflightUnapproved.statusCode())

        // Protected API route and internal operator report endpoint remain fail-closed without auth.
        val protectedResp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/api/v1/account/profile")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(401, protectedResp.statusCode())

        val operatorResp = http.send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/internal/telemetry/funnels/weeks/2026-12-14")).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertEquals(401, operatorResp.statusCode())
    }

    @Test
    @Order(99)
    fun `rate limit triggers 429 and ignores spoofed X-Forwarded-For from untrusted peer`() {
        var saw429 = false
        repeat(25) { idx ->
            val resp = http.send(
                HttpRequest.newBuilder(ingestUri())
                    .header("Content-Type", "application/json")
                    .header("X-Forwarded-For", "198.51.100.${idx + 10}")
                    .POST(HttpRequest.BodyPublishers.ofString("""{"event":"feature_opened_flights"}"""))
                    .build(),
                HttpResponse.BodyHandlers.ofString(),
            )
            if (resp.statusCode() == 429) saw429 = true
        }
        assertTrue(saw429)
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_funnel_ingest_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
            registry.add("telemetry.funnels.enabled") { true }
            registry.add("telemetry.funnels.per-source-per-minute") { 20 }
            registry.add("telemetry.funnels.service-per-minute") { 100 }
            registry.add("tripventory.web.allowed-origins") { "https://app.example.test" }
            registry.add("tripventory.security.google.allowed-audiences") { "synth-test-client-id.apps.googleusercontent.com" }
        }
    }
}
