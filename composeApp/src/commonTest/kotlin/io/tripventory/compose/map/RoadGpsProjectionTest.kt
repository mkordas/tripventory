package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RoadGpsProjectionTest {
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
