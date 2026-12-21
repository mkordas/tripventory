package io.tripventory.backend.observability

import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource
import java.util.stream.Stream

/**
 * One compact matrix for the logging representation: value kind x separator form (raw, encoded, double-encoded,
 * mixed) x gap length (short, collapsed, long) x position relative to the 1024-character window. Encodings deeper
 * than double are not decoded and are not in the matrix.
 * Whatever the writing, no sensitive value may appear in any part of the redacted output.
 */
class PiiEncodingMatrixTest {

    @ParameterizedTest(name = "{0} | separator {1} | gap {2} | prefix {3}")
    @MethodSource("cases")
    fun aSensitiveValueNeverAppearsInTheRedactedOutput(
        kind: String,
        separator: String,
        gap: Int,
        prefix: Int,
        input: String,
        secrets: List<String>,
    ) {
        val output = PiiRedactor.redactForLog(input)
        for (secret in secrets) {
            assertFalse(output.contains(secret), "a value leaked for $kind with separator $separator: $output")
        }
    }

    companion object {
        private val SEPARATORS = listOf(
            "," to "raw comma",
            " " to "raw space",
            "_" to "underscore",
            "-" to "raw hyphen",
            "%2C" to "encoded comma",
            "%20" to "encoded space",
            "%2D" to "encoded hyphen",
            "%252C" to "double-encoded comma",
            "%2520" to "double-encoded space",
            "%252D%2520" to "double-encoded hyphen and space",
            ",%2520" to "mixed comma and double-encoded space",
            "%20_%2C" to "mixed encoded and raw",
        )
        private val GAPS = listOf(1, 16, 40)
        private val PREFIXES = listOf(0, 1000, 1020, 1100)

        /** "x " words before the value, so the value starts after a space and may straddle the window cut. */
        private fun lead(prefix: Int) = "x ".repeat(prefix / 2)

        @JvmStatic
        fun cases(): Stream<Arguments> {
            val out = mutableListOf<Arguments>()
            for ((separator, label) in SEPARATORS) for (gap in GAPS) for (prefix in PREFIXES) {
                val run = separator.repeat(gap)
                out += Arguments.of(
                    "coordinate pair", label, gap, prefix,
                    lead(prefix) + "50.0755381" + run + "14.4378001 end",
                    listOf("50.0755381", "14.4378001"),
                )
                out += Arguments.of(
                    "labelled latitude", label, gap, prefix,
                    lead(prefix) + "lat" + run + "50.0755381 end",
                    listOf("50.0755381"),
                )
                out += Arguments.of(
                    "booking reference", label, gap, prefix,
                    lead(prefix) + "PNR" + run + "ABC123 end",
                    listOf("ABC123"),
                )
            }
            return out.stream()
        }
    }
}
