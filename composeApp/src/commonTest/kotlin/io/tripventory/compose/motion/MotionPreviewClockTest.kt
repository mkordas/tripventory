package io.tripventory.compose.motion

import kotlin.test.Test
import kotlin.test.assertEquals

class MotionPreviewClockTest {
    @Test
    fun holdsTheLastFrameAndDoesNotWrap() {
        val total = 450
        val last = MotionPreviewClock.lastIndex(total)
        val (frame, leftover) = MotionPreviewClock.advance(last, total, MotionPreviewClock.NANOS_PER_FRAME * 5, 0)
        assertEquals(last, frame)
        assertEquals(0, leftover)
        assertEquals(0, MotionPreviewClock.clamp(-3, total))
        assertEquals(last, MotionPreviewClock.step(last, total, 10))
        assertEquals(0, MotionPreviewClock.step(5, total, -100))
    }

    @Test
    fun advancesExactlyOneFramePerTick() {
        val (frame, leftover) = MotionPreviewClock.advance(10, 450, MotionPreviewClock.NANOS_PER_FRAME, 0)
        assertEquals(11, frame)
        assertEquals(0, leftover)
        val almost = MotionPreviewClock.NANOS_PER_FRAME - 1
        val (same, rest) = MotionPreviewClock.advance(10, 450, almost, 0)
        assertEquals(10, same)
        assertEquals(almost, rest)
        val (next, zero) = MotionPreviewClock.advance(10, 450, 1, rest)
        assertEquals(11, next)
        assertEquals(0, zero)
    }

    @Test
    fun emptyTimelineStaysAtZero() {
        assertEquals(0 to 0L, MotionPreviewClock.advance(4, 0, 1_000_000, 0))
        assertEquals(0, MotionPreviewClock.clamp(9, 1))
    }
}
