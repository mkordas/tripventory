package io.tripventory.shared.domain.motion

/** A scene placed on the global frame axis; span is half-open `[startFrame, endFrame)`. */
data class TimelineScene(
    val scene: MotionScene,
    val index: Int,
    val startFrame: Int,
    val endFrame: Int,
    /** Frames at the start shared with the previous scene (0 for CUT). */
    val overlapFrames: Int,
)

/** What a scene looks like at one global frame; no state from other frames is needed. */
data class ActiveScene(
    val timelineScene: TimelineScene,
    val localFrame: Int,
    /** 0..1000 progress through the scene, eased with the scene's easing. */
    val progressPermille: Int,
    /** 0..1000 opacity: ramps up during the fade-in and down while the next scene fades in. */
    val opacityPermille: Int,
)

data class MotionTimeline(val scenes: List<TimelineScene>, val totalFrames: Int) {
    /** Scenes visible at [frame], back to front; empty outside `[0, totalFrames)`. Pure function of the frame. */
    fun activeAt(frame: Int): List<ActiveScene> {
        if (frame < 0 || frame >= totalFrames) return emptyList()
        return scenes.filter { frame >= it.startFrame && frame < it.endFrame }.map { ts ->
            val local = frame - ts.startFrame
            val len = ts.endFrame - ts.startFrame
            var opacity = 1000
            if (ts.overlapFrames > 0 && local < ts.overlapFrames) opacity = minOf(opacity, rampPermille(local, ts.overlapFrames))
            val next = scenes.getOrNull(ts.index + 1)
            if (next != null && next.overlapFrames > 0 && frame >= next.startFrame) {
                opacity = minOf(opacity, 1000 - rampPermille(frame - next.startFrame, next.overlapFrames))
            }
            ActiveScene(ts, local, MotionEasingMath.ease(ts.scene.easing, local, maxOf(1, len - 1)), opacity)
        }
    }

    // Frame-centred ramp so the first overlapped frame is already partially visible and the last is not yet full.
    private fun rampPermille(frameInOverlap: Int, overlap: Int): Int = ((2 * frameInOverlap + 1) * 1000) / (2 * overlap)
}

object MotionTimelineCompiler {
    /** Total frames after overlaps; usable on unvalidated scenes (clamped at 0). */
    fun totalFrames(scenes: List<MotionScene>): Int {
        var total = 0L
        scenes.forEachIndexed { i, s ->
            total += s.frames
            if (i > 0 && s.transition == MotionTransition.FADE) total -= s.transitionFrames
        }
        return total.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
    }

    /** Compile a validated script; the compiler recomputes total length, scripts never declare it. */
    fun compile(script: MotionScript): MotionTimeline {
        val placed = ArrayList<TimelineScene>(script.scenes.size)
        var cursor = 0
        script.scenes.forEachIndexed { i, s ->
            val overlap = if (i > 0 && s.transition == MotionTransition.FADE) s.transitionFrames else 0
            val start = cursor - overlap
            placed += TimelineScene(s, i, start, start + s.frames, overlap)
            cursor = start + s.frames
        }
        return MotionTimeline(placed, cursor)
    }
}

/** Integer fixed-point easing: identical on every platform, no floating point. */
object MotionEasingMath {
    /** [numerator]/[denominator] clamped to 0..1, result 0..1000. */
    fun ease(easing: MotionEasing, numerator: Int, denominator: Int): Int {
        val t = (numerator.toLong().coerceIn(0L, denominator.toLong()) * 1000 / denominator).toInt()
        return when (easing) {
            MotionEasing.LINEAR -> t
            MotionEasing.EASE_IN_OUT_CUBIC -> {
                val x = t.toLong()
                if (x < 500) (4 * x * x * x / 1_000_000).toInt()
                else {
                    val u = 1000 - x
                    (1000 - 4 * u * u * u / 1_000_000).toInt()
                }
            }
        }
    }
}

/** SplitMix64: tiny, fast, platform-independent; streams are derived, never shared, so seek order is irrelevant. */
class MotionRandom(seed: Long) {
    private var state = seed

    fun nextLong(): Long {
        state += -0x61c8864680b583ebL
        var z = state
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** Uniform-ish in `[0, bound)`; bound must be positive. */
    fun nextInt(bound: Int): Int {
        require(bound > 0)
        return ((nextLong() ushr 33) % bound).toInt()
    }

    companion object {
        /** Seed for one scene derived from project seed + scene id (FNV-1a over UTF-8), independent of scene order. */
        fun forScene(projectSeed: Long, sceneId: String, salt: Int = 0): MotionRandom {
            var h = -0x340d631b7bdddcdbL // FNV offset basis
            for (b in sceneId.encodeToByteArray()) h = (h xor (b.toLong() and 0xff)) * 0x100000001b3L
            return MotionRandom(h xor projectSeed xor (salt.toLong() shl 40))
        }
    }
}

data class MotionParticle(val index: Int, val xPermille: Int, val yPermille: Int, val startFrame: Int, val lifeFrames: Int)

object MotionParticles {
    /** Particle `i` depends only on (seed, sceneId, i), so any frame can be evaluated in any order. */
    fun generate(projectSeed: Long, sceneId: String, count: Int, sceneFrames: Int): List<MotionParticle> =
        (0 until count.coerceIn(0, MotionLimits.MAX_PARTICLES)).map { i ->
            val rnd = MotionRandom.forScene(projectSeed, sceneId, salt = i + 1)
            val life = minOf(15 + rnd.nextInt(46), maxOf(1, sceneFrames))
            MotionParticle(i, rnd.nextInt(1001), rnd.nextInt(1001), rnd.nextInt(maxOf(1, sceneFrames - life + 1)), life)
        }
}
