package io.tripventory.compose.motion

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.tripventory.shared.domain.motion.MotionFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class CollectorMotionTest {
    private val fill = Rect(left = 20f, top = 40f, right = 140f, bottom = 60f)

    @Test
    fun `progress geometry depends only on the requested frame`() {
        val renders = listOf(10, 0, 5, 5, 0, 10).map {
            CollectorFrame.at(it, 11, CollectorMotion.STANDARD).fillRight(fill)
        }
        assertEquals(listOf(140f, 20f, 80f, 80f, 20f, 140f), renders)
    }

    @Test
    fun `terminal and reduced motion frames use the static paint at full width`() {
        val still = CollectorFrame.Still
        assertEquals(still, CollectorFrame.at(10, 11, CollectorMotion.STANDARD))
        for (frame in 0..10) {
            assertEquals(still, CollectorFrame.at(frame, 11, CollectorMotion.REDUCED))
        }
        assertEquals(still, CollectorFrame.at(0, 1, CollectorMotion.STANDARD))
        assertEquals(fill.right, still.fillRight(fill))
    }

    @Test
    fun `seek clamps to the available endpoints and an empty scene has no frame`() {
        assertEquals(0, CollectorFrame.at(-1, 11, CollectorMotion.STANDARD).fillPermille)
        assertEquals(CollectorFrame.Still, CollectorFrame.at(11, 11, CollectorMotion.STANDARD))
        assertFailsWith<IllegalArgumentException> { CollectorFrame.at(0, 0, CollectorMotion.STANDARD) }
    }

    @Test
    fun `overlay clearance scales on both supported formats`() {
        for (format in MotionFormat.entries) {
            val size = Size(format.width.toFloat(), format.height.toFloat())
            val bounds = MotionSafeArea.REELS_V1.bounds(size)
            val studio = MotionSafeArea.REELS_V1.studioBounds(size)
            assertEquals(size.width / 2f, studio.center.x, 0.001f)
            assertEquals(size.height / 2f, studio.center.y, 0.001f)
            assertEquals(0.90f, studio.width / size.width, 0.001f)
            assertEquals(0.85f, studio.height / size.height, 0.001f)
            val frame = MotionSafeArea.REELS_V1.centeredBounds(size)
            assertEquals(size.width / 2f, frame.center.x, 0.001f)
            assertEquals(size.height / 2f, frame.center.y, 0.001f)
            assertTrue(frame.left >= bounds.left && frame.top >= bounds.top)
            assertTrue(frame.right <= bounds.right + 0.001f && frame.bottom <= bounds.bottom + 0.001f)
            assertEquals(0.08f, bounds.left / size.width, 0.0001f)
            assertEquals(0.12f, bounds.top / size.height, 0.0001f)
            assertEquals(0.15f, (size.width - bounds.right) / size.width, 0.0001f)
            assertEquals(0.22f, (size.height - bounds.bottom) / size.height, 0.0001f)
        }
    }

    @Test
    fun `Wrapped layout tokens preserve the original frame and body margins`() {
        val scale = CollectorLayoutTokens.scale(1080f)
        assertEquals(40f, CollectorLayoutTokens.frameMargin(scale))
        assertEquals(76f, CollectorLayoutTokens.contentPadding(scale))
        assertEquals(1760f, CollectorLayoutTokens.bodyBottom(1920f, scale))
        assertEquals(1190f, CollectorLayoutTokens.bodyBottom(1350f, scale))
    }
}
