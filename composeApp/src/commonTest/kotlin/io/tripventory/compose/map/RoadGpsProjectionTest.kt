package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoadGpsProjectionTest {
    @Test
    fun singleInlandStopKeepsCoastlineInViewWithoutChangingRouteZoom() {
        val paris = WorldMapProjection.project(2.3522, 48.8566)
        val atlantic = WorldMapProjection.project(-7.0, 48.8566)
        for ((width, height) in listOf(358f to 240f, 1000f to 400f)) {
            val viewport = FlightRouteViewport.fitProjected(
                listOf(paris), width, height, maxZoom = roadTripFitZoom(1, hasTrack = false),
            )
            fun screenX(point: Pair<Float, Float>) = point.first * width * viewport.zoom + viewport.translateX
            assertEquals(width / 2f, screenX(paris), 1f)
            assertTrue(screenX(atlantic) in 0f..(width / 2f))
        }
        assertEquals(600f, roadTripFitZoom(1, hasTrack = true))
        assertEquals(600f, roadTripFitZoom(2, hasTrack = false))
    }

    @Test
    fun projectedAntimeridianTrackKeepsOrderAndScalesWithoutWrapping() {
        val track = listOf(UnwrappedPoint(0.0, 179.0), UnwrappedPoint(0.0, 181.0), UnwrappedPoint(0.0, 183.0))
        val points = roadGpsOffsets(track, 800f, 400f)
        assertTrue(points.zipWithNext().all { (left, right) -> left.x < right.x })
        val edge = WorldMapProjection.projectUnwrapped(180.0, 0.0).first * 800f
        assertTrue(points.first().x < edge)
        assertTrue(points.last().x > edge)
        assertEquals(Offset(WorldMapProjection.projectUnwrapped(183.0, 0.0).first * 800f, 200f), points.last())
        assertEquals(points.map { Offset(it.x * 2f, it.y * 2f) }, roadGpsOffsets(track, 1600f, 800f))
        assertEquals(emptyList(), roadGpsOffsets(emptyList(), 800f, 400f))
    }
}
