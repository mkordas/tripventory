package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.sin

/**
 * One short arrival on the sign-in globe that ends in the still composition.
 * Read [seconds] only while drawing: a frame must never recompose or lay out the screen.
 */
@Stable
internal class WelcomeMotion(still: Boolean) {
    var seconds by mutableFloatStateOf(if (still) END else 0f)
        private set

    /** 1 while moving. Falls to 0 when a slow device blends early into the still picture. */
    var presence by mutableFloatStateOf(if (still) 0f else 1f)
        private set

    val finished get() = seconds >= END
    private var retiring = false
    private var frames = 0
    private var slowFrames = 0

    fun finish() {
        seconds = END
        presence = 0f
    }

    fun advance(elapsed: Float) {
        if (finished) return
        // Startup hitches are isolated; count slow frames instead of averaging one long stall.
        if (elapsed > SLOW_FRAME) slowFrames++
        if (++frames == WINDOW) {
            if (slowFrames > WINDOW / 2) retiring = true
            frames = 0
            slowFrames = 0
        }
        // Never leap across the globe after a stall.
        seconds += elapsed.coerceIn(0f, MAX_STEP)
        if (retiring) presence -= elapsed.coerceAtLeast(0f) / RETIRE
        if (finished || presence <= 0f) finish()
    }

    companion object {
        const val END = 9f
        const val WINDOW = 20
        const val SLOW_FRAME = .037f
        const val MAX_STEP = .05f
        const val RETIRE = .35f
        /** Faster displays gain nothing visible here, so do not repaint above about 60 fps. */
        const val MIN_STEP = .0125f
    }
}

internal class WelcomePlane(val progress: Float, val alpha: Float)

/** The route and its timing, in fractions of the globe image. */
internal object WelcomeRoute {
    val start = Offset(.06f, .57f)
    val control1 = Offset(.19f, .22f)
    val control2 = Offset(.37f, .24f)
    val end = Offset(.475f, .41f)

    /** Where the aircraft rests in the still composition. */
    const val REST = .357f
    private const val DEPART = .4f
    private const val LAND = 4.6f
    private const val RETURN = 5.4f

    fun point(t: Float): Offset {
        val u = 1 - t
        return start * (u * u * u) + control1 * (3 * u * u * t) + control2 * (3 * u * t * t) + end * (t * t * t)
    }

    /** Clockwise screen rotation for artwork that already points up and right. */
    fun rotation(t: Float): Float {
        val u = 1 - t
        val d = (control1 - start) * (u * u) + (control2 - control1) * (2 * u * t) + (end - control2) * (t * t)
        return (atan2(d.y, d.x) * 180 / PI).toFloat() + 41f
    }

    fun plane(seconds: Float): WelcomePlane {
        if (seconds < RETURN) {
            val time = ((seconds - DEPART) / (LAND - DEPART)).coerceIn(0f, 1f)
            val t = time * time * (3 - 2 * time)
            return WelcomePlane(t, (t / .06f).coerceIn(0f, 1f) * ((1 - t) / .08f).coerceIn(0f, 1f))
        }
        val left = 1 - ((seconds - RETURN) / (WelcomeMotion.END - RETURN)).coerceIn(0f, 1f)
        val t = REST * (1 - left * left * left)
        return WelcomePlane(t, (t / .06f).coerceIn(0f, 1f))
    }

    /** The route is drawn by the first flight and then stays. */
    fun drawn(seconds: Float) = if (seconds < LAND) plane(seconds).progress else 1f

    /** Age 0..1 of an arrival ring, or null when it is not visible. */
    fun ring(seconds: Float, index: Int): Float? =
        ((seconds - LAND + .2f - index * .55f) / 1.6f).takeIf { it > 0f && it < 1f }

    /** Extra star brightness 0..1. It fades out so that the last frame equals the still picture. */
    fun twinkle(seconds: Float, index: Int): Float {
        val fade = (seconds / .8f).coerceIn(0f, 1f) * ((WelcomeMotion.END - seconds) / 1.5f).coerceIn(0f, 1f)
        return fade * (.5f + .5f * sin(seconds * (1.5f + index % 4 * .35f) + index * 2.4f))
    }
}

@Composable
internal fun rememberWelcomeMotion(visible: Boolean): WelcomeMotion {
    val motion = remember { WelcomeMotion(still = !visible || platformPrefersReducedMotion()) }
    val foreground = rememberMotionAppLifecycle()
    LaunchedEffect(motion, visible) {
        if (!visible || coroutineContext[MotionDurationScale]?.scaleFactor == 0f) motion.finish()
        if (motion.finished) return@LaunchedEffect
        val generation = snapshotFlow { foreground.current }.first { it.inForeground }.pauseGeneration
        var last = withFrameNanos { it }
        while (!motion.finished) {
            val now = withFrameNanos { it }
            // Leaving the page ends the arrival; it neither runs hidden nor resumes half way.
            if (!foreground.canAdvance(generation)) motion.finish()
            val elapsed = (now - last) / 1e9f
            if (elapsed < WelcomeMotion.MIN_STEP) continue
            last = now
            motion.advance(elapsed)
        }
    }
    return motion
}
