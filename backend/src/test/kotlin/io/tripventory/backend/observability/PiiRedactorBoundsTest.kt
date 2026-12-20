package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Long or repetitive input is bounded before the regexes run: no stack overflow, no quadratic cost on the log path. */
class PiiRedactorBoundsTest {
    @Test
    fun overlongAndRepetitiveInputIsBoundedWithoutOverflowingTheStack() {
        val inputs = listOf(
            "PNR" + ",".repeat(4000),
            "PNR" + " ".repeat(4000),
            "1.111" + " ".repeat(4000),
            "lat" + " ".repeat(10_000),
            "a".repeat(8000),
            "x/".repeat(5000),
        )
        for (input in inputs) {
            val started = System.nanoTime()
            val result = PiiRedactor.redact(input)
            val millis = (System.nanoTime() - started) / 1_000_000
            assertTrue(result.length <= 1100, "bounded output for ${input.take(8)}")
            assertTrue(millis < 2000, "redaction stays fast for ${input.take(8)} (took ${millis}ms)")
        }
    }

    @Test
    fun aTokenStraddlingTheCutIsRemovedNotHalfKept() {
        val token = "Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7"
        val input = "a".repeat(1000) + " " + token + "x".repeat(200)
        val result = PiiRedactor.redact(input)
        assertTrue(!result.contains(token.take(20)), "no partial token survives: $result")
    }
}
