package io.tripventory.compose

import androidx.compose.ui.graphics.vector.PathParser
import io.tripventory.compose.resources.readBundledResourceBytes
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class FlightMarksPackTest {
    @Test
    fun bundledSvgLayersParseAndHaveLabels() = runTest {
        // The JVM unit-test target has no native drawing backend. Parse the SVG commands without allocating a canvas.
        val silhouettes = mutableSetOf<String>()
        val marks = readBundledResourceBytes("files/flight-marks.tsv").decodeToString().lineSequence()
            .filter { it.isNotBlank() }.map { row ->
                val fields = row.split('\t')
                val (key, base, accent) = fields
                if (fields.size > 3) {
                    assertEquals("silhouette", fields[3], key)
                    silhouettes.add(key)
                }
                assertFalse(PathParser().parsePathString(base).toNodes().isEmpty(), key)
                assertFalse(PathParser().parsePathString(accent).toNodes().isEmpty(), key)
                key
            }.toSet()
        assertEquals(33, marks.size)
        val aircraft = listOf("744", "388", "787", "777", "350", "7M8", "32N", "AT7", "DH4", "E90", "223")
        assertEquals(aircraft.map { checkNotNull(aircraftMark(it)) }.toSet(), silhouettes)
        for (locale in listOf("en", "pl", "fr", "it", "de", "pt", "es")) {
            val labels = readBundledResourceBytes("files/i18n/$locale.properties").decodeToString().lineSequence()
                .filter { it.startsWith("flightd.mark_") && it.substringAfter('=').isNotBlank() }
                .map { it.substringBefore('=').removePrefix("flightd.mark_") }.toSet()
            assertEquals(marks, labels, locale)
        }
    }
}
