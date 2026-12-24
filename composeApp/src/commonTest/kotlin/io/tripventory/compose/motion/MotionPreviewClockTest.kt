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

    @Test
    fun adaptiveCadenceSupportsV1AndV2AcrossDisplayRefreshRates() {
        // 120 Hz display (~8.333 ms vsync) driving a 60 fps v2 timeline: 2 vsyncs = 1 frame.
        val hz120 = 8_333_333L
        val (f1, r1) = MotionPreviewClock.advanceAdaptive(0, 630, hz120, 0L, fps = 60)
        assertEquals(0, f1)
        val (f2, _) = MotionPreviewClock.advanceAdaptive(f1, 630, hz120, r1, fps = 60)
        assertEquals(1, f2)

        // 90 Hz display (~11.111 ms vsync) driving a 30 fps v1 timeline: 3 vsyncs = 1 frame.
        val hz90 = 11_111_111L
        var frame = 0
        var rest = 0L
        repeat(3) {
            val next = MotionPreviewClock.advanceAdaptive(frame, 450, hz90, rest, fps = 30)
            frame = next.first
            rest = next.second
        }
        assertEquals(1, frame)
    }

    @Test
    fun adaptiveCadenceClampsBackgroundOrHitchDeltaSpikes() {
        // A 5-second delta spike (e.g. background return or GC hitch) must be clamped to MAX_FRAME_DELTA_NANOS (100 ms).
        val (v1Frame, _) = MotionPreviewClock.advanceAdaptive(0, 450, 5_000_000_000L, 0L, fps = 30)
        assertEquals(3, v1Frame)
        val (v2Frame, _) = MotionPreviewClock.advanceAdaptive(0, 630, 5_000_000_000L, 0L, fps = 60)
        assertEquals(6, v2Frame)
    }

    @Test
    fun playbackTimeFormatsV1AndV2Accurately() {
        assertEquals("0:00", MotionPreviewClock.playbackTime(0, 450, fps = 30))
        assertEquals("0:15", MotionPreviewClock.playbackTime(449, 450, fps = 30))
        assertEquals("0:00", MotionPreviewClock.playbackTime(0, 630, fps = 60))
        assertEquals("0:05", MotionPreviewClock.playbackTime(300, 630, fps = 60))
        assertEquals("0:10", MotionPreviewClock.playbackTime(629, 630, fps = 60))
    }

    @Test
    fun playbackStateHandlesTransportSeekReplayAndBackgroundPause() {
        val state = MotionPlaybackState(totalFrames = 630, fps = 60)
        assertEquals(0, state.frame)
        assertEquals(false, state.playing)

        state.play()
        assertEquals(true, state.playing)
        state.advanceTo(120)
        assertEquals(120, state.frame)
        assertEquals("0:02", state.timeLabel())

        // Backgrounding pauses playback cleanly without changing frame position.
        val epochBeforeBg = state.playbackEpoch
        state.onForegroundChanged(false)
        assertEquals(false, state.playing)
        assertEquals(120, state.frame)
        assertEquals(epochBeforeBg + 1, state.playbackEpoch)

        // Seeking pauses and clamps; replay restarts from 0.
        state.seek(9999)
        assertEquals(629, state.frame)
        assertEquals(false, state.playing)
        state.togglePlay()
        assertEquals(0, state.frame)
        assertEquals(true, state.playing)

        state.advanceTo(629)
        assertEquals(false, state.playing)
        state.replay()
        assertEquals(0, state.frame)
        assertEquals(true, state.playing)
    }
}
