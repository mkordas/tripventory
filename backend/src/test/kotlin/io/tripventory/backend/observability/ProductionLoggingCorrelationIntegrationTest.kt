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
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/**
 * Runs the production `prod` profile (ECS console output from application.yml) against a real HTTP server and
 * checks that the wired PII customizer and the request correlation id hold for real requests.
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
        output.lineSequence().filter { it.startsWith("{") }.map { objectMapper.readTree(it) }.toList()

    @Test
    fun errorResponseAndEcsLogShareTheRequestIdAndCarryNoPii(output: CapturedOutput) {
        val requestId = UUID.randomUUID().toString()

        val response = get("/test/fail", requestId)

        assertEquals(500, response.statusCode())
        assertEquals(requestId, response.headers().firstValue("X-Request-Id").orElse(null))
        assertEquals(requestId, objectMapper.readTree(response.body())["requestId"].asText())

        val errorLine = ecsLines(output.all).single { it["message"]?.asText()?.startsWith("Unhandled API error") == true }
        assertEquals(requestId, errorLine["requestId"].asText())
        assertEquals("[redacted-email]", errorLine["error"]["message"].asText().substringAfter("boom for "))
        assertTrue(errorLine["error"]["stack_trace"].asText().contains("[redacted-email]"))
        assertFalse(output.all.contains("jan.kowalski@example.org"))
        assertFalse(output.all.contains("person@example.com"))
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

            val lines = ecsLines(output.all)
            expected.forEach { (tag, id) ->
                val line = if (tag % 4 == 0) {
                    lines.single { it["message"]?.asText()?.startsWith("Unhandled API error") == true && it["requestId"]?.asText() == id }
                } else {
                    lines.single { it["message"]?.asText() == "echo tag=$tag owner=[redacted-email]" }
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
        assertTrue(UUID.fromString(fresh).toString() == fresh)

        val replaced = get("/test/echo?tag=invalid", "not-a-uuid").headers().firstValue("X-Request-Id").orElseThrow()
        assertNotEquals("not-a-uuid", replaced)

        val lines = ecsLines(output.all)
        assertEquals(fresh, lines.single { it["message"]?.asText() == "echo tag=fresh owner=[redacted-email]" }["requestId"].asText())
        assertEquals(failedId, lines.single { it["message"]?.asText()?.startsWith("Unhandled API error") == true }["requestId"].asText())
    }
}
