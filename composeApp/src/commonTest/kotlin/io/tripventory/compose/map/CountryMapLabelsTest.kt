package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import io.tripventory.shared.explore.GeoPoint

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
        assertTrue(region.anchors.all { it.point.lat in 0.0..8.0 && it.point.lon in 0.0..8.0 })
        assertTrue(region.anchors.none { it.point.lon > 2.0 && it.point.lat > 2.0 && it.point.lat < 6.0 })
        assertTrue(region.anchors.all { it.clearanceDegrees > 0 })
        assertTrue(region.anchors.zipWithNext().all { (a, b) -> a.clearanceDegrees >= b.clearanceDegrees })
    }

    @Test
    fun labelClearanceMeasuresNearestBoundaryNotBoundingBox() {
        val square = WorldMapRing("SQUARE", floatArrayOf(0f, 0f, 4f, 0f, 4f, 4f, 0f, 4f, 0f, 0f), 0f, 4f, 0f, 4f)
        val center = countryLabelClearance(square, GeoPoint(2.0, 2.0))
        val edge = countryLabelClearance(square, GeoPoint(2.0, 0.1))
        assertTrue(center > 1.9)
        assertTrue(edge < 0.11)
    }

    @Test
    fun elongatedCountryFitsLabelWithoutCrossingItsBorder() {
        val outline = listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 20f), Offset(0f, 20f))
        assertTrue(countryLabelRectFits(Rect(20f, 4f, 80f, 16f), outline))
        assertFalse(countryLabelRectFits(Rect(20f, 4f, 101f, 16f), outline))
        assertFalse(countryLabelRectFits(Rect(110f, 4f, 150f, 16f), outline))
    }

    @Test
    fun concaveBorderCannotCrossLabelEvenWhenItsCentreIsInside() {
        val outline = listOf(Offset(0f, 0f), Offset(100f, 0f), Offset(100f, 100f),
            Offset(60f, 100f), Offset(60f, 35f), Offset(45f, 35f), Offset(45f, 100f), Offset(0f, 100f))
        assertFalse(countryLabelRectFits(Rect(10f, 20f, 75f, 50f), outline))
        assertTrue(countryLabelRectFits(Rect(10f, 5f, 75f, 20f), outline))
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
