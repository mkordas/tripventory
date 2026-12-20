package io.tripventory.backend.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.LoggingEvent
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.json.JsonWriter

class PiiRedactingJsonMembersCustomizerTest {
    private val writer = JsonWriter.of<ILoggingEvent> { members ->
        members.add("message") { event -> event.formattedMessage }
        members.add("requestId") { event -> event.mdcPropertyMap["requestId"] }
        members.add("error.message") { event -> event.throwableProxy?.message }
        members.add("error.stack_trace") { event -> event.throwableProxy?.message?.let { "stack: $it" } }
        PiiRedactingJsonMembersCustomizer().customize(members)
    }

    private val token = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
    private val requestId = "3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b"

    private fun render(message: String, error: String? = null): String {
        val event = LoggingEvent().apply {
            level = Level.INFO
            loggerName = "io.tripventory.test.PiiLogger"
            this.message = message
            mdcPropertyMap = mapOf("requestId" to requestId)
        }
        if (error != null) {
            val ex = RuntimeException(error)
            event.setThrowableProxy(ch.qos.logback.classic.spi.ThrowableProxy(ex))
        }
        return writer.writeToString(event)
    }

    @Test
    fun `logged message and exception text carry no PII`() {
        val json = render(
            message = "Login for person@example.com with Bearer abc.def.ghi " +
                "share $token from 50.0755381,14.4378001 PNR ABC123",
            error = "failed for jan.kowalski@example.org at 48.85661,2.35222 PNR: XYZ789"
        )

        listOf(
            "person@example.com", "jan.kowalski@example.org", "abc.def.ghi", token,
            "50.0755381", "14.4378001", "48.85661", "2.35222", "ABC123", "XYZ789"
        ).forEach { secret -> assertFalse(json.contains(secret), "leaked $secret in $json") }

        assertTrue(json.contains("[redacted-email]"))
        assertTrue(json.contains("[redacted-token]"))
        assertTrue(json.contains("[redacted-coordinates]"))
        assertTrue(json.contains("PNR [redacted]"))
    }

    @Test
    fun `request id correlation field and non-sensitive text are kept`() {
        val json = render(message = "GET /api/v1/trips finished for class io.tripventory.visits.VisitRepository")

        assertTrue(json.contains("\"requestId\":\"$requestId\""), json)
        assertTrue(json.contains("io.tripventory.visits.VisitRepository"), json)
        assertTrue(json.contains("GET /api/v1/trips finished"), json)
    }

    @Test
    fun `a 43-character run without mixed case and digits is not treated as a token`() {
        val allLower = "a".repeat(43)
        val json = render(message = "key=$allLower")

        assertTrue(json.contains(allLower), json)
    }
}
