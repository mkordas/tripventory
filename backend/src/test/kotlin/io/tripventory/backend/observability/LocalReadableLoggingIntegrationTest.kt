package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.TestPropertySource
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** The local profile keeps the readable console pattern; only the prod profile switches to ECS JSON. */
@ExtendWith(OutputCaptureExtension::class)
@SpringBootTest(classes = [CorrelationProbeApplication::class], webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("local")
@TestPropertySource(properties = ["spring.flyway.enabled=false"])
class LocalReadableLoggingIntegrationTest {
    @LocalServerPort lateinit var port: String

    @Test
    fun localProfileWritesReadableLines(output: CapturedOutput) {
        val response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://localhost:$port/test/echo?tag=local")).GET().build(),
            HttpResponse.BodyHandlers.ofString()
        )
        assertTrue(response.statusCode() == 200)

        assertTrue(output.all.lineSequence().any { it.contains("echo tag=local") && it.contains("[requestId:") }, output.all)
        assertFalse(output.all.lineSequence().any { it.startsWith("{\"@timestamp\"") })
    }
}
