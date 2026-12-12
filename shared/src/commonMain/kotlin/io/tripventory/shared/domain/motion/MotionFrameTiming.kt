package io.tripventory.shared.domain.motion

/** Shared half-open scene time and fade sampling for v1 presets and v2 compositions. */
data class MotionFrameTiming(val localFrame: Int, val progressPermille: Int, val opacityPermille: Int)

internal fun motionFrameTiming(
    frame: Int,
    start: Int,
    end: Int,
    overlap: Int,
    nextStart: Int?,
    nextOverlap: Int,
    easing: MotionEasing,
): MotionFrameTiming? {
    if (frame !in start until end) return null
    val local = frame - start
    var opacity = if (overlap > 0 && local < overlap) motionFadeRamp(local, overlap) else 1000
    if (nextStart != null && nextOverlap > 0 && frame >= nextStart) {
        opacity = minOf(opacity, 1000 - motionFadeRamp(frame - nextStart, nextOverlap))
    }
    return MotionFrameTiming(local, MotionEasingMath.ease(easing, local, maxOf(1, end - start - 1)), opacity)
}

// Sample at the frame centre so neither endpoint of a fade is repeated.
private fun motionFadeRamp(frame: Int, frames: Int): Int = ((2 * frame + 1) * 1000) / (2 * frames)
