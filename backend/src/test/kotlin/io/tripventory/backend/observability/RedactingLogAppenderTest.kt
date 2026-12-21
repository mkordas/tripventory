package io.tripventory.backend.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.classic.spi.LoggingEvent
import ch.qos.logback.classic.spi.ThrowableProxy
import ch.qos.logback.core.read.ListAppender
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.springframework.boot.json.JsonWriter

/**
 * The appender wrapper is the only place logs are redacted, so every encoder sees the same redacted event. These tests
 * drive the wrapper directly and render the result both as text (development) and as JSON (ECS, production).
 */
class RedactingLogAppenderTest {
    private val token = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
    private val requestId = "3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b"

    private fun wrapped(): Pair<ListAppender<ILoggingEvent>, RedactingLogAppender> {
        val sink = ListAppender<ILoggingEvent>().apply { start() }
        return sink to RedactingLogAppender(sink).also { it.start() }
    }

    private fun event(message: String, error: String? = null, args: Array<Any?>? = null): LoggingEvent =
        LoggingEvent().apply {
            level = Level.INFO
            loggerName = "io.tripventory.test.PiiLogger"
            this.message = message
            this.argumentArray = args
            this.mdcPropertyMap = mapOf("requestId" to requestId, "user" to "jan@" + "pro" + "be.io")
            if (error != null) setThrowableProxy(ThrowableProxy(RuntimeException(error, IllegalStateException("cause $error"))))
        }

    private val secrets = listOf(
        "person@" + "pro" + "be.io", "jan.kowalski@" + "pro" + "be.org", "abc.def.ghi", token,
        "50.0755381", "14.4378001", "48.85661", "2.35222", "ABC123", "XYZ789"
    )

    private val jsonWriter = JsonWriter.of<ILoggingEvent> { members ->
        members.add("message") { event: ILoggingEvent -> event.formattedMessage }
        members.add("requestId") { event: ILoggingEvent -> event.mdcPropertyMap["requestId"] }
        members.add("error.message") { event: ILoggingEvent -> event.throwableProxy?.message }
        members.add("error.cause") { event: ILoggingEvent -> event.throwableProxy?.cause?.message }
    }

    @Test
    fun `text and json renderings of the same event carry no personal data`() {
        val (sink, appender) = wrapped()
        appender.doAppend(
            event(
                message = "Login for person@" + "pro" + "be.io with Bearer abc.def.ghi share $token from 50.0755381,14.4378001 PNR ABC123",
                error = "failed for jan.kowalski@" + "pro" + "be.org at 48.85661,2.35222 PNR: XYZ789",
                args = arrayOf("person@" + "pro" + "be.io")
            )
        )
        val redacted = sink.list.single()

        val text = redacted.formattedMessage + " " + redacted.mdcPropertyMap.values.joinToString() +
            " " + redacted.throwableProxy.message + " " + redacted.throwableProxy.cause.message
        val json = jsonWriter.writeToString(redacted)
        for (secret in secrets) {
            assertFalse(text.contains(secret), "leaked $secret in text")
            assertFalse(json.contains(secret), "leaked $secret in json")
        }
        assertTrue(json.contains("[redacted-email]") && json.contains("[redacted-token]") && json.contains("[redacted-coordinates]"))
    }

    @Test
    fun `the appended event is a copy and the original is left unchanged`() {
        val (sink, appender) = wrapped()
        val original = event(message = "mail person@" + "pro" + "be.io")
        appender.doAppend(original)

        assertEquals("mail person@" + "pro" + "be.io", original.message)
        assertTrue(sink.list.single().formattedMessage.contains("[redacted-email]"))
    }

    @Test
    fun `request id and ordinary text are kept`() {
        val (sink, appender) = wrapped()
        appender.doAppend(event(message = "GET /api/v1/trips finished for class io.tripventory.visits.VisitRepository"))
        val json = jsonWriter.writeToString(sink.list.single())

        assertTrue(json.contains("\"requestId\":\"$requestId\""), json)
        assertTrue(json.contains("GET /api/v1/trips finished for class io.tripventory.visits.VisitRepository"), json)
    }

    @Test
    fun `string arguments are redacted and other arguments are kept`() {
        val (sink, appender) = wrapped()
        appender.doAppend(event(message = "x {} {}", args = arrayOf("person@" + "pro" + "be.io", 42)))
        val args = sink.list.single().argumentArray

        assertEquals("[redacted-email]", args[0])
        assertEquals(42, args[1])
    }

    @Test
    fun `wrapping an appender twice does not wrap it again`() {
        val sink = ListAppender<ILoggingEvent>().apply { start() }
        val once = RedactingLogAppender(sink).also { it.start() }
        val twice = RedactingLogAppender(once).also { it.start() }
        twice.doAppend(event(message = "mail person@" + "pro" + "be.io"))

        // The inner wrapper redacts, the outer one redacts the already-redacted text: the result is the same single marker.
        assertEquals("mail [redacted-email]", sink.list.single().formattedMessage)
    }
}
