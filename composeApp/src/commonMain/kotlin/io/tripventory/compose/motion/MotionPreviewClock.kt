package io.tripventory.compose.motion

import io.tripventory.shared.domain.motion.MotionLimits
import io.tripventory.shared.domain.motion.ActiveScene
import io.tripventory.shared.domain.motion.MotionTimeline

/** Integer timeline playback: seeking and pause never invent frames, and the last frame holds. */
internal object MotionPreviewClock {
    const val FPS = MotionLimits.FPS
    const val NANOS_PER_FRAME = 1_000_000_000L / FPS

    /** Cap any single display tick so background resume or thermal hitches never teleport across scenes. */
    const val MAX_FRAME_DELTA_NANOS = 100_000_000L

    fun nanosPerFrame(fps: Int): Long {
        require(fps > 0) { "fps must be positive: $fps" }
        return 1_000_000_000L / fps
    }

    fun lastIndex(totalFrames: Int): Int = (totalFrames - 1).coerceAtLeast(0)

    fun clamp(frame: Int, totalFrames: Int): Int =
        if (totalFrames <= 0) 0 else frame.coerceIn(0, lastIndex(totalFrames))

    fun advance(frame: Int, totalFrames: Int, elapsedNanos: Long, leftoverNanos: Long): Pair<Int, Long> =
        advanceAtRate(frame, totalFrames, elapsedNanos, leftoverNanos, FPS)

    /** Adaptive display cadence: supports 30 fps (v1) and 60 fps (v2) timelines with hitch clamping. */
    fun advanceAdaptive(
        frame: Int,
        totalFrames: Int,
        elapsedNanos: Long,
        leftoverNanos: Long,
        fps: Int = FPS,
        maxDeltaNanos: Long = MAX_FRAME_DELTA_NANOS,
    ): Pair<Int, Long> = advanceAtRate(
        frame = frame,
        totalFrames = totalFrames,
        elapsedNanos = elapsedNanos.coerceIn(0L, maxDeltaNanos.coerceAtLeast(0L)),
        leftoverNanos = leftoverNanos,
        fps = fps,
    )

    private fun advanceAtRate(
        frame: Int,
        totalFrames: Int,
        elapsedNanos: Long,
        leftoverNanos: Long,
        fps: Int,
    ): Pair<Int, Long> {
        val frameNanos = nanosPerFrame(fps)
        if (totalFrames <= 1) return 0 to 0L
        val last = lastIndex(totalFrames)
        var acc = leftoverNanos.coerceAtLeast(0L) + elapsedNanos.coerceAtLeast(0L)
        var at = clamp(frame, totalFrames)
        while (acc >= frameNanos && at < last) {
            acc -= frameNanos
            at++
        }
        if (at >= last) acc = 0L
        return at to acc
    }

    fun step(frame: Int, totalFrames: Int, delta: Int): Int = clamp(frame + delta, totalFrames)

    fun playbackTime(frame: Int, totalFrames: Int, fps: Int = FPS): String {
        require(fps > 0) { "fps must be positive: $fps" }
        val seconds = (if (totalFrames > 0 && frame >= lastIndex(totalFrames)) totalFrames else frame.coerceAtLeast(0)) / fps
        return "${seconds / 60}:${(seconds % 60).toString().padStart(2, '0')}"
    }

    /** Last unblended frame of a generated scene, after its reveal and before the next fade. */
    fun presentationFrame(timeline: MotionTimeline, sceneIndex: Int): Int {
        val scene = timeline.scenes[sceneIndex]
        val next = timeline.scenes.getOrNull(sceneIndex + 1)
        return clamp(minOf(scene.endFrame, next?.startFrame ?: scene.endFrame) - 1, timeline.totalFrames)
    }
}

/** The outgoing scene stays opaque; the incoming scene is composited as a single layer. */
internal fun motionPreviewLayers(active: List<ActiveScene>, reduced: Boolean): List<Pair<ActiveScene, Int>> = when {
    reduced -> listOfNotNull(active.maxByOrNull { it.opacityPermille }?.let { it to 1000 })
    else -> active.mapIndexed { index, scene -> scene to if (index == 0) 1000 else scene.opacityPermille }
}
