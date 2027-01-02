package io.tripventory.autopilot

import io.tripventory.backend.observability.PiiRedactor
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Adversarial redaction tests covering tokens, coordinates, encodings, separators, casing, Unicode, and concurrency. */
class PiiRedactorAutopilotTest {
    @Test
    fun redactsTravelTogetherTokensAcrossEncodingsAndCasing() {
        val raw = "tvt_tok_SYNTH_EXAMPLE_TEST_0123456789ABCDEFGH"
        val inputs = listOf(
            "header=$raw",
            "HEADER=${raw.uppercase()}",
            "path=/public/travel-together?token=${raw.replace("_", "%5F")}",
            "Bearer $raw",
            "żółć $raw koniec"
        )
        for (line in inputs) {
            val out = PiiRedactor.redact(line)
            assertFalse(out.contains("0123456789ABCDEFGH", ignoreCase = true), "Leaked token in: $out")
        }
    }

    @Test
    fun redactsCoordinatesAcrossSeparatorsUnicodeAndLabels() {
        val inputs = listOf(
            "pos=45.492299,10.608503",
            "lat=45.492299 lon=10.608503",
            "LAT:45.649611;LON:10.856200",
            "szer. geogr.=45,6496 dł.=10,8562",
            "współrzędne: 45.869565 10.828587",
            "lat%3D45.766300%26lon%3D10.808790",
            "45.869565°N 10.828587°E"
        )
        for (line in inputs) {
            val out = PiiRedactor.redact(line)
            assertFalse(out.contains("492299"), "Leaked coordinate in: $out")
            assertFalse(out.contains("649611"), "Leaked coordinate in: $out")
            assertFalse(out.contains("869565"), "Leaked coordinate in: $out")
            assertFalse(out.contains("766300"), "Leaked coordinate in: $out")
            assertTrue(out.contains("redacted", ignoreCase = true), "Expected redaction marker in: $out")
        }
    }

    @Test
    fun handlesConcurrentRedactionSafely() {
        val pool = Executors.newFixedThreadPool(4)
        val errors = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        repeat(80) { i ->
            pool.submit {
                try {
                    val msg = "user=$i tvt_tok_SYNTH_TEST_CONCURRENT_${"A".repeat(24)} lat=45.123456,lon=10.654321"
                    val out = PiiRedactor.redact(msg)
                    check(!out.contains("123456") && !out.contains("A".repeat(16)))
                } catch (t: Throwable) {
                    errors.add(t)
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS))
        assertTrue(errors.isEmpty(), "Concurrent redaction errors: $errors")
    }
}
