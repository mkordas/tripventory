package io.tripventory.compose.motion

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionForegroundStateTest {
    @Test
    fun backgroundAndResumeBetweenFramesRetiresTheOldGeneration() {
        val lifecycle = MotionForegroundState(true)
        val old = lifecycle.current.pauseGeneration
        lifecycle.update(false)
        lifecycle.update(false)
        assertFalse(lifecycle.canAdvance(old))
        lifecycle.update(true)
        assertTrue(lifecycle.current.inForeground)
        assertEquals(old + 1, lifecycle.current.pauseGeneration)
        assertFalse(lifecycle.canAdvance(old))
        assertTrue(lifecycle.canAdvance(old + 1))
    }
}
