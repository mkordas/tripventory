package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Runs the production `prod` profile (ECS console output from application.yml) against a real HTTP server.
 * Logging state is JVM-global, so another context with different logging config could flip the output format.
 * Every assertion on log content first checks that ECS lines exist, so a flip fails loudly instead of passing vacuously.
 */
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest(classes = [CorrelationProbeApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod")
@TestPropertySource(properties = ["spring.flyway.enabled=false"])
class ProductionLoggingCorrelationIntegrationTest {
    @LocalServerPort lateinit var port: String
    @Autowired lateinit var objectMapper: ObjectMapper

    private val client: HttpClient = HttpClient.newHttpClient()

    private fun get(path: String, requestId: String?): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
        requestId?.let { builder.header("X-Request-Id", it) }
        return client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun ecsLines(output: String): List<JsonNode> =
        output.lineSequence().filter { it.startsWith("{\"@timestamp\"") }.map { objectMapper.readTree(it) }.toList()

    private fun messageOf(line: JsonNode): String? = line["message"]?.asText()

    /**
     * The access line is written in the filter's finally block, which can run just after the client has received
     * the response. Poll for it with a bounded timeout instead of reading the output once.
     */
    private fun awaitLine(output: CapturedOutput, predicate: (JsonNode) -> Boolean): JsonNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            ecsOutput(output).firstOrNull(predicate)?.let { return it }
            check(System.nanoTime() < deadline) { "no matching ECS line; output: ${output.all.takeLast(800)}" }
            Thread.sleep(10)
        }
    }

    /** Each assertion on log content first proves the production ECS formatter is the active one. */
    private fun ecsOutput(output: CapturedOutput): List<JsonNode> {
        val lines = ecsLines(output.all)
        assertTrue(lines.isNotEmpty(), "ECS formatter is not active; output was: ${output.all.take(500)}")
        return lines
    }

    @Test
    fun errorResponseAndEcsLogShareTheRequestIdAndCarryNoPii(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/fail", requestId)

        assertEquals(500, response.statusCode())
        assertEquals(requestId, response.headers().firstValue("X-Request-Id").orElse(null))
        assertEquals(requestId, objectMapper.readTree(response.body())["requestId"].asText())

        val errorLine = ecsOutput(output).single { messageOf(it)?.startsWith("Unhandled API error") == true }
        assertEquals(requestId, errorLine["requestId"].asText())
        assertEquals("boom for [redacted-email]", errorLine["error"]["message"].asText())
        assertTrue(errorLine["error"]["stack_trace"].asText().contains("[redacted-email]"))
        assertFalse(output.all.contains("jan.kowalski@example.org"))
    }

    @Test
    fun everyPiiKindInARealRequestIsAbsentFromTheEcsLog(output: CapturedOutput) {
        val share = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
        val secrets = listOf(
            "person@example.com", "o'brien@example.com", "michał.kowalski@example.pl",
            "abc.def.ghi", share, "50.0755381", "14.4378001", "48.8566", "2.3522", "ABC123", "XYZ789"
        )
        val text = "Bearer abc.def.ghi | person@example.com | o'brien@example.com | michał.kowalski@example.pl | " +
            "share $share | at 50.0755381,14.4378001 | lat=48.8566&lon=2.3522 | PNR ABC123 | PNR ref XYZ789"

        val response = get("/test/pii?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8), UUID.randomUUID().toString())

        assertEquals(500, response.statusCode())
        val errorLine = ecsOutput(output).single { messageOf(it)?.startsWith("Unhandled API error") == true }
        val rendered = errorLine["error"]["message"].asText()
        listOf("[redacted-email]", "[redacted-token]", "[redacted-coordinates]", "PNR [redacted]", "Bearer [redacted]").forEach {
            assertTrue(rendered.contains(it), "expected $it in $rendered")
        }
        secrets.forEach { secret -> assertFalse(output.all.contains(secret), "leaked $secret") }
    }

    @Test
    fun accessLineAndErrorLineShareTheRequestId(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        get("/test/fail?x=secret-query-value", requestId)

        val access = awaitLine(output) { messageOf(it)?.startsWith("GET /test/fail 500 ") == true }
        val error = ecsOutput(output).single { messageOf(it)?.startsWith("Unhandled API error") == true }
        assertEquals(requestId, access["requestId"].asText())
        assertEquals(requestId, error["requestId"].asText())
        assertFalse(output.all.contains("secret-query-value"), "query string must never be logged")
    }

    @Test
    fun shareTokenInThePathNeverReachesTheLog(output: CapturedOutput) {
        val token = "tvs_snap_Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"

        val response = get("/test/snap/$token", UUID.randomUUID().toString())

        assertEquals(200, response.statusCode())
        val access = awaitLine(output) { messageOf(it)?.startsWith("GET /test/snap/") == true }
        assertTrue(Regex("GET /test/snap/\\[redacted-token\\] 200 \\d+ms").matches(messageOf(access)!!), messageOf(access))
        assertFalse(output.all.contains(token), "share token leaked into the log")
        assertFalse(output.all.contains("Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"), "token body leaked")
    }

    @Test
    fun unknownPathStillCarriesTheRequestId() {
        val requestId = UUID.randomUUID().toString()

        val response = get("/does-not-exist", requestId)

        assertEquals(requestId, response.headers().firstValue("X-Request-Id").orElse(null))
    }

    @Test
    fun concurrentRequestsKeepTheirOwnRequestIdInResponsesAndLogs(output: CapturedOutput) {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val expected = (1..32).associateWith { UUID.randomUUID().toString() }
            val futures = expected.map { (tag, id) ->
                pool.submit(Callable {
                    if (tag % 4 == 0) {
                        val response = get("/test/fail", id)
                        Triple(tag, id, response.headers().firstValue("X-Request-Id").orElse(null) to objectMapper.readTree(response.body())["requestId"].asText())
                    } else {
                        val response = get("/test/echo?tag=$tag", id)
                        Triple(tag, id, response.headers().firstValue("X-Request-Id").orElse(null) to response.body())
                    }
                })
            }
            futures.forEach { future ->
                val (_, id, observed) = future.get()
                assertEquals(id, observed.first)
            }

            val lines = ecsOutput(output)
            expected.forEach { (tag, id) ->
                val line = if (tag % 4 == 0) {
                    lines.single { messageOf(it)?.startsWith("Unhandled API error") == true && it["requestId"]?.asText() == id }
                } else {
                    lines.single { messageOf(it) == "echo tag=$tag owner=[redacted-email]" }
                }
                assertEquals(id, line["requestId"].asText(), "tag $tag logged under the wrong request id")
            }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun requestWithoutAValidHeaderGetsAFreshIdAndNothingLeaksIntoTheNextRequest(output: CapturedOutput) {
        val failedId = UUID.randomUUID().toString()
        get("/test/fail", failedId)

        val fresh = get("/test/echo?tag=fresh", null).headers().firstValue("X-Request-Id").orElseThrow()
        assertNotEquals(failedId, fresh)
        assertEquals(fresh, UUID.fromString(fresh).toString())

        val replaced = get("/test/echo?tag=invalid", "not-a-uuid").headers().firstValue("X-Request-Id").orElseThrow()
        assertNotEquals("not-a-uuid", replaced)

        val lines = ecsOutput(output)
        assertEquals(fresh, lines.single { messageOf(it) == "echo tag=fresh owner=[redacted-email]" }["requestId"].asText())
        assertEquals(failedId, lines.single { messageOf(it)?.startsWith("Unhandled API error") == true }["requestId"].asText())
    }
}
