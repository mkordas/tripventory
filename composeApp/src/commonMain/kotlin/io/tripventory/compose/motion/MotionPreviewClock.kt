package io.tripventory.compose.motion

import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.ActiveScene

/** Integer 30 fps playback: seeking and pause never invent frames, and the last frame holds. */
internal object MotionPreviewClock {
    const val FPS = MotionLimits.FPS
    const val NANOS_PER_FRAME = 1_000_000_000L / FPS

    fun lastIndex(totalFrames: Int): Int = (totalFrames - 1).coerceAtLeast(0)

    fun clamp(frame: Int, totalFrames: Int): Int =
        if (totalFrames <= 0) 0 else frame.coerceIn(0, lastIndex(totalFrames))

    fun advance(frame: Int, totalFrames: Int, elapsedNanos: Long, leftoverNanos: Long): Pair<Int, Long> {
        if (totalFrames <= 1) return 0 to 0L
        val last = lastIndex(totalFrames)
        var acc = leftoverNanos + elapsedNanos.coerceAtLeast(0)
        var at = clamp(frame, totalFrames)
        while (acc >= NANOS_PER_FRAME && at < last) {
            acc -= NANOS_PER_FRAME
            at++
        }
        if (at >= last) acc = 0
        return at to acc
    }

    fun step(frame: Int, totalFrames: Int, delta: Int): Int = clamp(frame + delta, totalFrames)
}

/** The outgoing scene stays opaque; the incoming scene is composited as a single layer. */
internal fun motionPreviewLayers(active: List<ActiveScene>, reduced: Boolean): List<Pair<ActiveScene, Int>> = when {
    reduced -> listOfNotNull(active.maxByOrNull { it.opacityPermille }?.let { it to 1000 })
    else -> active.mapIndexed { index, scene -> scene to if (index == 0) 1000 else scene.opacityPermille }
}
