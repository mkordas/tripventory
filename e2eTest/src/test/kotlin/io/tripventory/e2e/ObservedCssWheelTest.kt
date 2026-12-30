package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

@Tag("smoke")
class ObservedCssWheelTest {
    private fun frame(y: Double, anchor: Double = y - 609.0, dpr: Double = 3.0,
                      paneY: Double = 32.0, anchorHeight: Double = 1949.0) =
        WheelCssFrame(WheelCssRect(0.0, paneY, 390.0, 732.0), 390.0, 844.0, dpr,
            listOf(WheelCssRect(34.0, y, 157.0, 104.0), WheelCssRect(20.0, anchor, 350.0, anchorHeight)))

    @Test
    fun `both exact red initial positions use a bounded CSS step rather than the oscillating DPR multiplier`() {
        for (start in listOf(801.328125, 885.328125)) {
            val wheel = ObservedCssWheel()
            val command = wheel.command(500.0, 322.2)
            assertEquals(322.2, command, 0.001)
            assertEquals(1.0, wheel.observe(frame(start), frame(start - command), command)!!, 0.001)
            assertEquals(100.0, wheel.command(100.0, 322.2), 0.001)
        }
    }

    @Test
    fun `old delta over three CSS delivery learns from real displacement before compensating`() {
        val wheel = ObservedCssWheel()
        val command = wheel.command(300.0, 322.2)
        assertEquals(300.0, command, 0.001)
        assertEquals(1.0 / 3.0, wheel.observe(frame(800.0), frame(700.0), command)!!, 0.001)
        assertEquals(900.0, wheel.command(300.0, 322.2), 0.001)
    }

    @Test
    fun `a physical overshoot corrects using the measured gain not the DPR`() {
        val wheel = ObservedCssWheel()
        val command = wheel.command(300.0, 322.2)
        assertEquals(3.0, wheel.observe(frame(800.0), frame(-100.0), command)!!, 0.001)
        assertEquals(-100.0, wheel.command(-300.0, 322.2), 0.001)
    }

    @Test
    fun `initial responsive hydration without vertical movement cannot calibrate or amplify wheel`() {
        val wheel = ObservedCssWheel()
        assertNull(wheel.observe(frame(801.328, anchorHeight = 1663.328),
            frame(801.328, anchorHeight = 1855.328), 322.2))
        assertEquals(322.2, wheel.command(322.2, 322.2), 0.001)
        assertNull(wheel.observe(frame(801.328), frame(701.328, anchor = 192.328), 322.2))
        assertEquals(322.2, wheel.command(322.2, 322.2), 0.001)
    }

    @Test
    fun `pane and density changes retire the calibration and wrong direction does not learn`() {
        val wheel = ObservedCssWheel()
        wheel.observe(frame(800.0), frame(700.0), 300.0)
        assertNull(wheel.observe(frame(700.0), frame(800.0), 300.0))
        assertEquals(900.0, wheel.command(300.0, 322.2), 0.001)
        assertNull(wheel.observe(frame(700.0), frame(650.0, dpr = 2.0), 300.0))
        assertEquals(300.0, wheel.command(300.0, 322.2), 0.001)
        assertNull(wheel.observe(frame(700.0), frame(650.0, paneY = 40.0), 300.0))
        assertEquals(300.0, wheel.command(300.0, 322.2), 0.001)
    }

    @Test
    fun `measured extreme slow movement cannot expand the old command cap`() {
        val wheel = ObservedCssWheel()
        wheel.observe(frame(800.0), frame(790.0), 300.0)
        assertEquals(966.6, wheel.command(500.0, 322.2), 0.001)
    }
}
