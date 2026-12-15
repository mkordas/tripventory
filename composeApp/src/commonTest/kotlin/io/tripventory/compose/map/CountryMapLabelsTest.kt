package io.tripventory.compose.map

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountryMapLabelsTest {
    @Test
    fun labelAnchorsStayInsideConcaveTerritoryAndUseOnlyLargestRing() {
        // A C-shaped territory: its bounding-box centre lies in water.
        val main = WorldMapRing("TEST", floatArrayOf(
            0f, 0f, 8f, 0f, 8f, 2f, 2f, 2f, 2f, 6f, 8f, 6f, 8f, 8f, 0f, 8f, 0f, 0f
        ), 0f, 8f, 0f, 8f)
        val island = WorldMapRing("TEST", floatArrayOf(
            20f, 20f, 21f, 20f, 21f, 21f, 20f, 21f, 20f, 20f
        ), 20f, 21f, 20f, 21f)
        val region = countryLabelRegions(listOf(island, main)).single()
        assertEquals("TEST", region.key)
        assertTrue(region.anchors.isNotEmpty())
        assertTrue(region.anchors.all { it.lat in 0.0..8.0 && it.lon in 0.0..8.0 })
        assertTrue(region.anchors.none { it.lon > 2.0 && it.lat > 2.0 && it.lat < 6.0 })
    }

    @Test
    fun tinyAndAntimeridianSpanningRingsDoNotGenerateMisleadingLabels() {
        val tiny = WorldMapRing("TINY", floatArrayOf(0f, 0f, 0.1f, 0f, 0.1f, 0.1f, 0f, 0f),
            0f, 0.1f, 0f, 0.1f)
        val wrap = WorldMapRing("WRAP", floatArrayOf(-179f, 0f, 179f, 0f, 179f, 2f, -179f, 0f),
            -179f, 179f, 0f, 2f)
        assertTrue(countryLabelRegions(listOf(tiny, wrap)).isEmpty())
    }
}
