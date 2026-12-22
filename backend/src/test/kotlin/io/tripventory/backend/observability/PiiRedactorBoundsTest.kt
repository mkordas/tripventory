package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors

/**
 * Long, repetitive and boundary-crossing input: redaction stays bounded and fast, overlong output is explicitly marked,
 * and no window of a secret survives near the 1024-character cut.
 */
class PiiRedactorBoundsTest {
    private val secrets = listOf(
        "tvs_snap_Qz8vN1xRk2mT9pLw3HsYc0eUfJ4aBdG6iOnXtWrVkM7",
        "jan.kowalski@gmail.com",
        "PNR 4NX7QZ",
        "52.2297,21.0122",
        "50.0755381 14.4378001",
    )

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
            // Separator runs collapse to one space, so only inputs that stay overlong after collapsing are marked.
            if (input.startsWith("a") || input.startsWith("x/")) {
                assertTrue(result.endsWith("[truncated]"), "explicit marker for ${input.take(8)}")
            }
            assertTrue(millis < 2000, "redaction stays fast for ${input.take(8)} (took ${millis}ms)")
        }
    }

    @Test
    fun inputWithinTheLimitIsRedactedWithoutTruncationMarker() {
        assertEquals("plain text", PiiRedactor.redact("plain text"))
        assertFalse(PiiRedactor.redact("PNR 4NX7QZ").contains("truncated"))
    }

    @Test
    fun secretsStraddlingTheBoundaryNeverShowAnyWindowOfTheValue() {
        for (secret in secrets) {
            for (offset in 900..1100) {
                val input = "a".repeat(offset) + " " + secret + " " + "b".repeat(300)
                val result = PiiRedactor.redactForLog(input)
                for (start in 0..secret.length - 8) {
                    val window = secret.substring(start, start + 8)
                    assertFalse(result.contains(window), "offset $offset leaks window '$window'")
                }
            }
        }
    }

    @Test
    fun aCoordinatePairSeparatedByALongRunNeverLeavesOneValueVisible() {
        val gaps = listOf(
            " ".repeat(400), ",".repeat(400), "%20".repeat(200), " ,".repeat(200), "%2C ".repeat(120),
            "%26".repeat(200), "%3A".repeat(200), "%25".repeat(200), "%28".repeat(200), "%252C".repeat(120),
            "%3D".repeat(200), "%2D".repeat(200), "(".repeat(400), ":".repeat(400),
        )
        for (gap in gaps) {
            for (start in listOf(700, 740, 760)) {
                val result = PiiRedactor.redactForLog("a".repeat(start) + " 52.2297" + gap + "21.0122")
                assertFalse(result.contains("52.2297"), "single latitude leaks after gap ${gap.take(6)} at $start: $result")
            }
        }
    }

    @Test
    fun aValueStraddlingTheTruncationCutNeverShowsItsOpeningPart() {
        for (separator in listOf(" ", ",", "%2C", "_")) {
            for (start in 960..1040) {
                val input = "a".repeat(start) + " 52.2297" + separator + "21.0122 tail"
                val result = PiiRedactor.redactForLog(input)
                assertFalse(result.contains("52.2297"), "latitude visible at $start after '$separator': $result")
                assertFalse(result.contains("21.0122"), "longitude visible at $start after '$separator': $result")
            }
        }
    }

    @Test
    fun concurrentRedactionOfBoundaryInputsDoesNotLeakOrFail() {
        val pool = Executors.newFixedThreadPool(8)
        try {
            val futures = (0 until 64).map { index ->
                pool.submit<String> {
                    PiiRedactor.redactForLog("a".repeat(100 + index) + " PNR 4NX7QZ " + "b".repeat(1000))
                }
            }
            for (future in futures) {
                val result = future.get()
                assertFalse(result.contains("4NX7QZ"), "leaked booking reference")
                assertTrue(result.endsWith("[truncated]"))
            }
        } finally {
            pool.shutdown()
        }
    }
}
