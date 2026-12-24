package io.tripventory.compose.flight.journey

import androidx.compose.runtime.snapshots.Snapshot
import io.tripventory.compose.motion.MotionForegroundState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class JourneyReplayClockTest {
    @Test
    fun replayPausesEvenIfBackgroundAndResumeHappenBetweenFrames() = runTest {
        for (reduced in listOf(false, true)) {
            val foreground = MotionForegroundState(true)
            val ticks = Channel<Long>(Channel.UNLIMITED)
            var progress = 0.2
            var playing = true
            val clock = launch {
                runJourneyReplayClock(
                    foreground, foreground.current.pauseGeneration, reduced, 4,
                    { playing }, { progress }, { progress = it }, { playing = false },
                    awaitFrameNanos = { ticks.receive() },
                    awaitReducedTick = { ticks.receive(); Unit },
                )
            }
            runCurrent()
            ticks.send(0L)
            if (!reduced) ticks.send(50_000_000L)
            runCurrent()
            assertTrue(progress > 0.2)
            val before = progress
            foreground.update(false)
            foreground.update(true)
            Snapshot.sendApplyNotifications()
            // No next animation frame or delayed tick is needed to retire playback.
            runCurrent()
            assertFalse(playing)
            assertTrue(clock.isCompleted)
            assertEquals(before, progress)

            // An explicit new Play captures the new pause generation.
            playing = true
            val resumed = launch {
                runJourneyReplayClock(
                    foreground, foreground.current.pauseGeneration, reduced, 4,
                    { playing }, { progress }, { progress = it }, { playing = false },
                    awaitFrameNanos = { ticks.receive() },
                    awaitReducedTick = { ticks.receive(); Unit },
                )
            }
            runCurrent()
            ticks.send(100_000_000L)
            if (!reduced) ticks.send(150_000_000L)
            runCurrent()
            assertTrue(progress > before)
            foreground.update(false)
            Snapshot.sendApplyNotifications()
            runCurrent()
            assertFalse(playing)
            assertTrue(resumed.isCompleted)
            ticks.close()
        }
    }

    @Test
    fun stalePlayRequestDoesNotResetOrAdvanceReplay() = runTest {
        val foreground = MotionForegroundState(true)
        val stale = foreground.current.pauseGeneration
        foreground.update(false)
        foreground.update(true)
        var progress = 1.0
        var playing = true
        runJourneyReplayClock(
            foreground, stale, false, 4,
            { playing }, { progress }, { progress = it }, { playing = false },
            awaitFrameNanos = { error("A stale request must not wait for a frame.") },
        )
        assertFalse(playing)
        assertEquals(1.0, progress)
    }
}
