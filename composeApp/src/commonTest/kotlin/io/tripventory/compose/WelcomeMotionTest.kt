package io.tripventory.compose

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WelcomeMotionTest {
    @Test
    fun smoothDevicePlaysTheWholeArrivalAndStops() {
        val motion = WelcomeMotion(still = false)
        var frames = 0
        while (!motion.finished) { motion.advance(1 / 60f); check(++frames < 2000) }
        assertTrue(abs(frames - 540) <= 2, "$frames")
        assertEquals(WelcomeMotion.END, motion.seconds)
    }

    @Test
    fun slowDeviceFadesEarlyIntoTheStillPicture() {
        val motion = WelcomeMotion(still = false)
        var elapsed = 0f
        var previous = motion.presence
        while (!motion.finished) {
            motion.advance(.06f)
            elapsed += .06f
            assertTrue(motion.presence <= previous)
            previous = motion.presence
        }
        assertTrue(elapsed < 1.7f, "$elapsed")
    }

    @Test
    fun oneStartupStallNeitherLeapsNorEndsTheMotion() {
        val motion = WelcomeMotion(still = false)
        motion.advance(2f)
        assertEquals(WelcomeMotion.MAX_STEP, motion.seconds)
        repeat(60) { motion.advance(1 / 60f) }
        assertEquals(1f, motion.presence)
        assertFalse(motion.finished)
    }

    @Test
    fun reducedMotionStartsFinished() {
        assertTrue(WelcomeMotion(still = true).finished)
    }

    @Test
    fun flightIsContinuousAndEndsInTheStillComposition() {
        val rest = WelcomeRoute.plane(WelcomeMotion.END)
        assertEquals(WelcomeRoute.REST, rest.progress)
        assertEquals(1f, rest.alpha)
        assertEquals(1f, WelcomeRoute.drawn(WelcomeMotion.END))
        repeat(18) { assertEquals(0f, WelcomeRoute.twinkle(WelcomeMotion.END, it)) }
        repeat(3) { assertEquals(null, WelcomeRoute.ring(WelcomeMotion.END, it)) }
        var last = WelcomeRoute.plane(0f)
        repeat(900) {
            val now = WelcomeRoute.plane(it / 100f)
            // The aircraft may only change place while it is invisible.
            if (last.alpha > 0f && now.alpha > 0f) assertTrue(now.progress >= last.progress && now.progress - last.progress < .02f)
            assertTrue(abs(now.alpha - last.alpha) < .2f)
            last = now
        }
    }
}
