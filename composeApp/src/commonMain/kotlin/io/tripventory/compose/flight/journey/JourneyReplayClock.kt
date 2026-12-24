package io.tripventory.compose.flight.journey

import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import io.tripventory.compose.motion.MotionForegroundState
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Explicit playback never catches up or automatically resumes after a lifecycle pause. */
internal suspend fun runJourneyReplayClock(
    foreground: MotionForegroundState,
    generation: Long,
    reducedMotion: Boolean,
    speed: Int,
    playing: () -> Boolean,
    progress: () -> Double,
    onProgress: (Double) -> Unit,
    onPause: () -> Unit,
    awaitFrameNanos: suspend () -> Long = { withFrameNanos { it } },
    awaitReducedTick: suspend () -> Unit = { delay(250L) },
) = coroutineScope {
    if (!foreground.canAdvance(generation)) {
        onPause()
        return@coroutineScope
    }
    val playback = coroutineContext[Job]!!
    val pauseWatcher = launch {
        snapshotFlow { foreground.canAdvance(generation) }.first { !it }
        onPause()
        playback.cancel()
    }
    try {
        if (progress() >= 1.0) onProgress(0.0)
        var lastNanos = if (reducedMotion) 0L else awaitFrameNanos()
        while (playing() && progress() < 1.0) {
            if (!foreground.canAdvance(generation)) {
                onPause()
                break
            }
            val elapsedMs = if (reducedMotion) {
                awaitReducedTick()
                250L
            } else {
                val now = awaitFrameNanos()
                val delta = ((now - lastNanos) / 1_000_000L).coerceIn(0L, 100L)
                lastNanos = now
                delta
            }
            if (!foreground.canAdvance(generation)) {
                onPause()
                break
            }
            if (!playing()) break
            val next = advanceReplayProgress(progress(), elapsedMs, speed)
            onProgress(next)
            if (next >= 1.0) onPause()
        }
    } finally {
        pauseWatcher.cancel()
    }
}
