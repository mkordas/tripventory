package io.tripventory.compose.wrapped

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.tripventory.compose.globe.GlobeVector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldmarkMotionTest {
    private val size = Size(400f, 308f)

    @Test
    fun rotationAndDragMoveTheSphereWithoutMovingTheZoomLimits() {
        val motion = WorldmarkMotion()
        val initial = motion.pose.target
        motion.advance(18.0)
        assertTrue(GlobeVector.angle(initial, motion.pose.target) > 1.0)
        motion.advance(54.0)
        assertTrue(GlobeVector.angle(initial, motion.pose.target) < 1e-6)
        motion.drag(size, Offset(60f, -40f))
        assertTrue(GlobeVector.angle(initial, motion.pose.target) > 0.1)
        motion.magnify(100f)
        assertEquals(WorldmarkMotion.MAX_ZOOM, motion.zoom)
        motion.magnify(0.01f)
        assertEquals(WorldmarkMotion.MIN_ZOOM, motion.zoom)
        motion.magnify(Float.NaN)
        assertEquals(WorldmarkMotion.MIN_ZOOM, motion.zoom)
    }

    @Test
    fun tapsFollowTheFourOrbitsAtDifferentZoomLevels() {
        val motion = WorldmarkMotion()
        val center = Offset(200f, 154f)
        for (factor in listOf(1f, 0.8f, 1.25f)) {
            motion.magnify(factor)
            listOf(172.96f, 150.88f, 128.8f, 106.72f).forEachIndexed { index, dx ->
                val radius = dx * motion.zoom
                assertEquals(radius, motion.orbit(size.width, index, 4), 0.001f)
                // Major and minor axes at -14 degrees, plus the 12 o'clock tick.
                val major = Offset(0.970296f, -0.241922f) * radius
                val minor = Offset(0.193538f, 0.776237f) * radius
                for (offset in listOf(major, minor, -major, -minor, Offset(0f, -0.80856f * radius))) {
                    assertEquals(index, motion.ringAt(size, center + offset, 4))
                }
            }
            assertNull(motion.ringAt(size, center, 4))
            assertNull(motion.ringAt(size, Offset.Zero, 4))
            assertNull(motion.ringAt(size, center + Offset(-12f, -51f) * motion.zoom, 4))
        }
    }
}
