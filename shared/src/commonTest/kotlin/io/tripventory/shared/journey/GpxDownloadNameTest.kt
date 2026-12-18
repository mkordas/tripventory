package io.tripventory.shared.journey

import kotlin.test.Test
import kotlin.test.assertEquals

class GpxDownloadNameTest {
    @Test
    fun `a local file reflects the explicit trip title without path syntax`() {
        assertEquals("tripventory-Żółta-Dolina-Paris.gpx", gpxDownloadName("  Żółta Dolina / Paris!? "))
        assertEquals("tripventory-CON.gpx", gpxDownloadName("../CON"))
        assertEquals("tripventory-Dzień-2.gpx", gpxDownloadName("Dzień\u202E\n2"))
    }

    @Test
    fun `unnamed and unusable titles have a privacy-preserving generic fallback`() {
        for (title in listOf(null, "", "... / ..", "\n\u202E")) {
            assertEquals("tripventory-route.gpx", gpxDownloadName(title))
        }
    }

    @Test
    fun `long titles do not cut off the extension or leave trailing spaces or punctuation`() {
        assertEquals("tripventory-${"Ż".repeat(47)}.gpx", gpxDownloadName("${"Ż".repeat(47)} / z"))
        assertEquals("tripventory-${"Ż".repeat(48)}.gpx", gpxDownloadName("Ż".repeat(100)))
    }
}
