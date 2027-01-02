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
 * Runs the production `prod` profile (ECS console output from application.yml) against a real HTTP server, with the
 * probe routes enabled only by the `correlation-probe` profile. Logging state is JVM-global, so every assertion on log
 * content first checks that ECS lines exist: a flipped output format fails loudly instead of passing vacuously.
 * Every log line is matched by its own request id, so lines from other tests cannot satisfy an assertion.
 */
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest(classes = [CorrelationProbeApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("prod", "correlation-probe")
// Without a database there is no catalogue receipt for the readiness group.
@TestPropertySource(properties = ["spring.flyway.enabled=false", "management.endpoint.health.validate-group-membership=false"])
class ProductionLoggingCorrelationIntegrationTest {
    @LocalServerPort lateinit var port: String
    @Autowired lateinit var objectMapper: ObjectMapper

    private val client: HttpClient = HttpClient.newHttpClient()

    private fun get(path: String, requestId: String?): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI.create("http://localhost:$port$path"))
        requestId?.let { builder.header("X-Request-Id", it) }
        return client.send(builder.GET().build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun messageOf(line: JsonNode): String? = line["message"]?.asText()

    @Test
    fun aVeryLongPathIsAnsweredNormallyAndItsLogLineIsExplicitlyTruncated(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()
        val response = get("/nope/" + "x".repeat(5000), requestId)
        assertEquals(404, response.statusCode())
        // An unmatched path is never logged: the line carries the method, a marker and the status only.
        val line = lineFor(output, requestId, "GET ")
        assertTrue(messageOf(line)!!.matches(Regex("GET \\[unmatched] 404 \\d+ms")), messageOf(line))
        assertFalse(output.all.contains("xxxxxxxxxx"), "an unmatched path must not reach the log")
    }

    @Test
    fun authorizationAndLiveLinkHeaderValuesNeverReachTheLog(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()
        val request = HttpRequest.newBuilder(URI.create("http://localhost:$port/test/echo?tag=headers"))
            .header("X-Request-Id", requestId)
            .header("Authorization", "Bearer HdrSecretAuthValue0123456789")
            .header("Tripventory-Live-Link", "live-HdrSecretLinkValue0123456789")
            .GET()
            .build()
        client.send(request, HttpResponse.BodyHandlers.ofString())
        lineFor(output, requestId, "echo tag=headers ")
        assertFalse(output.toString().contains("HdrSecret"), "header values must never be logged")
    }

    private fun ecsLines(output: String): List<JsonNode> =
        output.lineSequence().filter { it.startsWith("{\"@timestamp\"") }.map { objectMapper.readTree(it) }.toList()

    private fun ecsOutput(output: CapturedOutput): List<JsonNode> {
        val lines = ecsLines(output.all)
        assertTrue(lines.isNotEmpty(), "ECS formatter is not active; output was: ${output.all.take(500)}")
        return lines
    }

    /**
     * Access and error lines are written around the response, so they can land just after the client has the response.
     * Poll for the one line with this request id and prefix, with a bounded timeout.
     */
    private fun lineFor(output: CapturedOutput, requestId: String, prefix: String): JsonNode {
        val deadline = System.nanoTime() + 5_000_000_000L
        while (true) {
            ecsOutput(output).firstOrNull { it["requestId"]?.asText() == requestId && messageOf(it)?.startsWith(prefix) == true }
                ?.let { return it }
            check(System.nanoTime() < deadline) { "no line for $requestId starting '$prefix'; output: ${output.all.takeLast(800)}" }
            Thread.sleep(10)
        }
    }

    @Test
    fun errorResponseAndEcsLogShareTheRequestIdAndCarryNoPii(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/fail", requestId)

        assertEquals(500, response.statusCode())
        assertEquals(requestId, response.headers().firstValue("X-Request-Id").orElse(null))
        assertEquals(requestId, objectMapper.readTree(response.body())["requestId"].asText())

        val errorLine = lineFor(output, requestId, "Unhandled API error")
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
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/pii?text=" + URLEncoder.encode(text, StandardCharsets.UTF_8), requestId)

        assertEquals(500, response.statusCode())
        val rendered = lineFor(output, requestId, "Unhandled API error")["error"]["message"].asText()
        listOf("[redacted-email]", "[redacted-token]", "[redacted-coordinates]", "PNR [redacted]", "Bearer [redacted]").forEach {
            assertTrue(rendered.contains(it), "expected $it in $rendered")
        }
        secrets.forEach { secret -> assertFalse(output.all.contains(secret), "leaked $secret") }
    }

    @Test
    fun accessLineAndErrorLineShareTheRequestId(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        get("/test/fail?x=secret-query-value", requestId)

        assertEquals(requestId, lineFor(output, requestId, "GET /test/fail 500 ")["requestId"].asText())
        assertEquals(requestId, lineFor(output, requestId, "Unhandled API error")["requestId"].asText())
        assertEquals(1, ecsOutput(output).count { it["requestId"]?.asText() == requestId && messageOf(it)?.startsWith("GET ") == true }, "exactly one access line per request")
        assertFalse(output.all.contains("secret-query-value"), "query string must never be logged")
    }

    @Test
    fun shareTokenInThePathNeverReachesTheLog(output: CapturedOutput) {
        val token = "tvs_snap_Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/snap/$token", requestId)

        assertEquals(200, response.statusCode())
        val access = lineFor(output, requestId, "GET /test/snap/")
        assertTrue(Regex("GET /test/snap/\\{token} 200 \\d+ms").matches(messageOf(access)!!), messageOf(access))
        assertFalse(output.all.contains(token), "share token leaked into the log")
    }

    @Test
    fun personalDataInThePathNeverReachesTheAccessLine(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/snap/john%40example.com+50.0755381%2C14.4378001+PNR%20ABC123", requestId)

        assertEquals(200, response.statusCode())
        val access = lineFor(output, requestId, "GET /test/snap/")
        assertTrue(messageOf(access)!!.matches(Regex("GET /test/snap/\\{token} 200 \\d+ms")), messageOf(access))
        listOf("john%40example.com", "50.0755381", "14.4378001", "ABC123").forEach { secret ->
            assertFalse(output.all.contains(secret), "leaked $secret into the log")
        }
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
                        id to (response.headers().firstValue("X-Request-Id").orElse(null) to objectMapper.readTree(response.body())["requestId"].asText())
                    } else {
                        val response = get("/test/echo?tag=$tag", id)
                        id to (response.headers().firstValue("X-Request-Id").orElse(null) to response.body())
                    }
                })
            }
            futures.forEach { future ->
                val (id, observed) = future.get()
                assertEquals(id, observed.first)
            }

            expected.forEach { (tag, id) ->
                if (tag % 4 == 0) {
                    assertEquals(id, lineFor(output, id, "Unhandled API error")["requestId"].asText(), "tag $tag error line")
                    assertEquals(id, lineFor(output, id, "GET /test/fail 500 ")["requestId"].asText(), "tag $tag access line")
                } else {
                    assertEquals(id, lineFor(output, id, "echo tag=$tag ")["requestId"].asText(), "tag $tag echo line")
                    assertEquals(id, lineFor(output, id, "GET /test/echo 200 ")["requestId"].asText(), "tag $tag access line")
                }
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

        assertEquals(fresh, lineFor(output, fresh, "echo tag=fresh ")["requestId"].asText())
        assertEquals(failedId, lineFor(output, failedId, "Unhandled API error")["requestId"].asText())
    }
}
