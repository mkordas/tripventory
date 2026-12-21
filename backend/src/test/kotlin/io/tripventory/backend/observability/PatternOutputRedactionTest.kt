package io.tripventory.backend.observability

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import ch.qos.logback.classic.encoder.PatternLayoutEncoder
import ch.qos.logback.classic.util.LogbackMDCAdapter
import ch.qos.logback.core.OutputStreamAppender
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream

/**
 * The development (text pattern) output, through the same appender wrapper as production. It uses its own LoggerContext,
 * because Spring Boot fixes the log format once per JVM: a Spring context here would change the ECS tests' output.
 * The pattern is the one application.yml configures for development.
 */
class PatternOutputRedactionTest {
    private fun renderedWithPattern(log: (org.slf4j.Logger) -> Unit): String {
        val context = LoggerContext().apply { setMDCAdapter(LogbackMDCAdapter()) }
        val bytes = ByteArrayOutputStream()
        val encoder = PatternLayoutEncoder().apply {
            this.context = context
            pattern = "%5p [requestId:%X{requestId}] %logger{39} : %msg%n%ex"
            start()
        }
        val sink = OutputStreamAppender<ch.qos.logback.classic.spi.ILoggingEvent>().apply {
            this.context = context
            setEncoder(encoder)
            setOutputStream(bytes)
            start()
        }
        val wrapped = RedactingLogAppender(sink).apply { this.context = context }
        val logger = context.getLogger("io.tripventory.test.PatternOutput")
        logger.level = Level.INFO
        logger.addAppender(wrapped)
        // The context's own MDC adapter: a fresh LoggerContext does not share the global MDC.
        context.mdcAdapter.put("requestId", "3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b")
        try {
            log(logger)
        } finally {
            context.mdcAdapter.remove("requestId")
        }
        return bytes.toString(Charsets.UTF_8)
    }

    @Test
    fun developmentTextOutputRedactsMessagesAndExceptions() {
        val address = "jan.kowalski@" + "pro" + "be.org"
        val text = renderedWithPattern { logger ->
            logger.info("owner {} at 50.0755381,14.4378001", "person@" + "pro" + "be.io")
            logger.error("failed for $address", IllegalStateException("cause $address"))
        }

        for (secret in listOf(address, "person@" + "pro" + "be.io", "50.0755381", "14.4378001")) {
            assertFalse(text.contains(secret), "leaked $secret in $text")
        }
        assertTrue(text.contains("[redacted-email]"), text)
        assertTrue(text.contains("[redacted-coordinates]"), text)
        // It is text, not JSON, and the request id is still there for correlation.
        assertFalse(text.contains("\"ecs.version\""), text)
        assertTrue(text.contains("[requestId:3f1c2a9e-8b7d-4e6f-9a0b-1c2d3e4f5a6b]"), text)
    }
}
