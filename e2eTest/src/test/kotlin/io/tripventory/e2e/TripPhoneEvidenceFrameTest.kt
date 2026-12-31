package io.tripventory.e2e

import com.microsoft.playwright.options.BoundingBox
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertEquals

class TripPhoneEvidenceFrameTest {
    private fun box(x: Double, y: Double, width: Double, height: Double) =
        BoundingBox().apply { this.x = x; this.y = y; this.width = width; this.height = height }

    @Test
    @Tag("smoke")
    fun actualDoneBoundsFitWithoutInventingAnObsoleteDock() {
        // Exact rendered Done rectangles and nav top from screenshot run 52892806890.
        // List extent is a synthetic rectangle meeting that nav, as the UI contract requires.
        val list = box(0.0, 0.0, 390.0, 764.0)
        val nav = box(0.0, 764.0, 390.0, 80.0)
        val frame = assertNotNull(tripPhoneEvidenceFrame(list, nav, 390, 844, false))
        assertEquals(756.0, frame.bottom)
        for (done in listOf(box(264.0, 654.0, 100.0, 40.0), box(280.0, 654.0, 84.0, 40.0))) {
            assertFalse(done.y + done.height <= 844.0 - 156.0)
            assertTrue(frame.contains(done))
        }
        // A truly obscured or clipped action or credited banner must still fail.
        assertFalse(frame.contains(box(280.0, 735.0, 84.0, 40.0)))
        assertFalse(frame.contains(box(370.0, 654.0, 84.0, 40.0)))
        assertFalse(frame.contains(box(20.0, 2.0, 340.0, 32.0)))
        assertNull(tripPhoneEvidenceFrame(list, nav, 390, 844, true))
        assertNull(tripPhoneEvidenceFrame(box(0.0, 0.0, 390.0, 780.0), nav, 390, 844, false))
        assertNull(tripPhoneEvidenceFrame(list, box(0.0, 0.0, 40.0, 844.0), 390, 844, false))
    }
}
