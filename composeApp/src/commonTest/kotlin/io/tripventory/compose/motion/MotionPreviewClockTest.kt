package io.tripventory.compose.motion

import io.tripventory.shared.domain.motion.ActiveScene
import io.tripventory.shared.domain.motion.MotionScene
import io.tripventory.shared.domain.motion.TimelineScene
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
    fun previewFadeKeepsOpaqueOutgoingAndReducedMotionUsesOneScene() {
        val first = ActiveScene(TimelineScene(MotionScene.Hook("a", 60, headlineKey = "motion.fixture.hook"), 0, 0, 60, 0), 55, 900, 400)
        val second = ActiveScene(TimelineScene(MotionScene.EndCard("b", 60, headlineKey = "motion.fixture.end"), 1, 50, 110, 10), 5, 100, 600)
        assertEquals(listOf(first to 1000, second to 600), motionPreviewLayers(listOf(first, second), false))
        assertEquals(listOf(second to 1000), motionPreviewLayers(listOf(first, second), true))
        assertEquals(listOf(first to 1000), motionPreviewLayers(listOf(first), false))
        assertEquals(emptyList(), motionPreviewLayers(emptyList(), true))
    }

    @Test
    fun emptyTimelineStaysAtZero() {
        assertEquals(0 to 0L, MotionPreviewClock.advance(4, 0, 1_000_000, 0))
        assertEquals(0, MotionPreviewClock.clamp(9, 1))
    }
}
