package io.tripventory.compose.fingerprint

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp

/** Critically damped follow: it can be retargeted at any moment and never jumps, overshoots or loses its speed. */
internal class Glide(value: Float, private val pace: Float) {
    var value = value
        private set
    var target = value
    private var speed = 0f

    val settled: Boolean get() = abs(target - value) < 1e-4f && abs(speed) < 1e-3f

    fun step(dt: Float) {
        val x = value - target
        val decay = exp(-pace * dt)
        val rate = (speed + pace * x) * dt
        value = target + (x + rate) * decay
        speed = (speed - pace * rate) * decay
        if (settled) snap(target)
    }

    fun snap(to: Float) { value = to; target = to; speed = 0f }

    /** Follows a finger: the value is where the hand is, and leaves with the hand's speed. */
    fun hold(to: Float) { snap(to) }
}

/**
 * Camera, focus and playback of one artwork. It owns no clock: the canvas calls [step] with real elapsed time, only while
 * [isMoving], so a still picture costs nothing.
 */
@Stable
internal class FingerprintViewState(mode: FingerprintMode, count: Int) {
    var total by mutableIntStateOf(count)
        private set
    var mode by mutableStateOf(mode)
        private set
    var focus by mutableIntStateOf(-1)
        private set
    var pose by mutableStateOf(FingerprintPose.of(mode, count))
        private set
    var isMoving by mutableStateOf(false)
        private set
    var turning by mutableStateOf(false)
        private set
    var reducedMotion = false

    /** Playback position from 0 to 1; 1 is today. */
    var progress by mutableFloatStateOf(1f)
        private set
    var playing by mutableStateOf(false)
        private set
    private var clock = FingerprintClock.even(count)

    private val tilt = Glide(mode.tilt, PACE)
    private val yaw = Glide(mode.yaw, PACE)
    private val zoom = Glide(1f, 7f)
    private val panX = Glide(0f, 7f)
    private val panY = Glide(0f, 7f)
    private val held = Glide(0f, 5.5f)
    private val pile = Glide(mode.pile, PACE)
    private var spin = 0f
    private var shownFocus = -1
    private var touching = false

    /** A running reveal. */
    var performance: FingerprintPerformance? by mutableStateOf(null)
        private set
    private var performed = 0f

    val count: Float get() = pose.count

    fun show(mode: FingerprintMode) {
        this.mode = mode
        spin = 0f
        turning = false
        tilt.target = mode.tilt
        pile.target = mode.pile
        yaw.target = FingerprintPose.nearest(yaw.value, mode.yaw)
        zoom.target = 1f; panX.target = 0f; panY.target = 0f
        wake()
    }

    fun reset() = show(mode)

    fun setClock(clock: FingerprintClock, total: Int) {
        // The same number of rings stays in view when only the pace of time changes.
        val shown = this.clock.count(progress).toInt()
        val atEnd = progress >= 1f || this.total == 0
        this.clock = clock
        this.total = total
        progress = if (atEnd) 1f else clock.progress(shown)
        wake()
    }

    fun seek(progress: Float) {
        endPerformance()
        playing = false
        this.progress = progress.coerceIn(0f, 1f)
        wake()
    }

    fun seekCount(count: Int) = seek(if (count >= total) 1f else clock.progress(count))

    fun togglePlay() {
        endPerformance()
        focusOn(-1)
        if (playing) playing = false
        else {
            if (progress >= 1f) progress = 0f
            playing = true
        }
        wake()
    }

    fun focusOn(layer: Int) {
        focus = layer.takeIf { it in 0 until total } ?: -1
        if (focus >= 0) { shownFocus = focus; held.target = 1f; playing = false } else held.target = 0f
        wake()
    }

    fun toggleTurning() { turning = !turning; spin = 0f; wake() }

    fun perform(performance: FingerprintPerformance) {
        focusOn(-1)
        held.snap(0f)
        playing = false
        progress = 1f
        zoom.target = 1f; panX.target = 0f; panY.target = 0f
        performed = 0f
        this.performance = performance
        wake()
    }

    fun endPerformance() { if (performance != null) { performance = null; wake() } }

    fun touch(down: Boolean) {
        touching = down
        if (down) { spin = 0f; turning = false; endPerformance() }
        wake()
    }

    fun drag(dx: Float, dy: Float, radius: Float) {
        if (zoom.value > 1.35f) {
            // Close up, a finger moves the piece instead of turning it.
            val limit = radius * zoom.value
            panX.hold((panX.value + dx).coerceIn(-limit, limit)); panY.hold((panY.value + dy).coerceIn(-limit, limit))
        } else {
            yaw.hold(yaw.value - dx / radius * 1.15f)
            tilt.hold((tilt.value - dy / radius * 0.9f).coerceIn(0f, FingerprintPose.MAX_TILT))
        }
        wake()
    }

    fun release(velocityX: Float, radius: Float) {
        if (zoom.value <= 1.35f) {
            spin = if (reducedMotion) 0f else (-velocityX / radius * 1.15f).coerceIn(-7f, 7f)
            // The hand decided between the two views; the selector follows it.
            val flat = tilt.value < FLAT
            follow(flat)
            tilt.target = if (flat) 0f else tilt.value.coerceAtLeast(0.7f)
        }
        touching = false
        wake()
    }

    /** Scales around a point given relative to the centre, so that what is under the fingers stays there. */
    fun zoomBy(factor: Float, atX: Float = 0f, atY: Float = 0f) {
        val from = zoom.value
        val to = (from * factor).coerceIn(FingerprintPose.MIN_ZOOM, FingerprintPose.MAX_ZOOM)
        val scale = to / from
        zoom.hold(to)
        panX.hold(atX - (atX - panX.value) * scale)
        panY.hold(atY - (atY - panY.value) * scale)
        wake()
    }

    fun nudge(turn: Float, lean: Float) {
        yaw.target += turn
        tilt.target = (tilt.target + lean).coerceIn(0f, FingerprintPose.MAX_TILT)
        follow(tilt.target < FLAT)
        wake()
    }

    /** Tilting the rings leads from one view to the other; the pile of outlines stays itself from every side. */
    private fun follow(flat: Boolean) {
        if (mode != FingerprintMode.OUTLINES) mode = if (flat) FingerprintMode.FINGERPRINT else FingerprintMode.SCULPTURE
    }

    private fun wake() { isMoving = true }

    /** Advances everything by [dt] seconds. Returns true in the one frame in which a new ring touches the piece. */
    fun step(dt: Float): Boolean {
        val time = dt.coerceIn(0f, 0.1f)
        var contact = false
        if (reducedMotion) {
            listOf(tilt, yaw, zoom, panX, panY, held, pile).forEach { it.snap(it.target) }
            spin = 0f; turning = false; performance = null
            if (playing) { playing = false; progress = 1f }
        } else {
            if (turning) spin = 0.32f
            if (spin != 0f && !touching) {
                yaw.hold(yaw.value + spin * time)
                if (!turning) { spin *= exp(-1.9f * time); if (abs(spin) < 0.02f) spin = 0f }
            }
            tilt.step(time)
            if (spin == 0f) yaw.step(time)
            zoom.step(time); panX.step(time); panY.step(time); held.step(time); pile.step(time)
            if (playing) {
                progress = (progress + time / clock.seconds).coerceAtMost(1f)
                if (progress >= 1f) playing = false
            }
            performance?.let { running ->
                val before = performed
                performed += time
                contact = before < running.contact && performed >= running.contact
                if (performed >= running.seconds) performance = null
            }
        }
        if (held.settled && held.value == 0f) shownFocus = -1
        val home = FingerprintPose(
            count = if (progress >= 1f) total.toFloat() else clock.count(progress),
            tilt = tilt.value, yaw = yaw.value, zoom = zoom.value, panX = panX.value, panY = panY.value,
            focus = shownFocus, focusAmount = held.value, pile = pile.value.coerceIn(0f, 1f),
        )
        pose = performance?.pose(performed, home) ?: home
        isMoving = touching || playing || turning || spin != 0f || performance != null ||
            !(tilt.settled && yaw.settled && zoom.settled && panX.settled && panY.settled && held.settled && pile.settled)
        if (!isMoving) normaliseYaw()
        return contact
    }

    private fun normaliseYaw() {
        val turn = (2 * PI).toFloat()
        if (abs(yaw.value) > turn) yaw.snap(yaw.value.mod(turn))
    }

    /** Pose of the settled piece, for stills. */
    fun restingPose(): FingerprintPose = FingerprintPose.of(mode, total)

    private companion object {
        const val PACE = 4.6f
        /** Less tilt than this is the view from above. */
        val FLAT = FingerprintMode.SCULPTURE.tilt * 0.45f
    }
}

/** What a reveal shows; [first] is the earliest ring that changes. */
internal class FingerprintPerformance(val news: FingerprintNews, val first: Int, private val total: Int) {
    /** A handful of new outer rings arrive as outlines. Otherwise the piece grows again from the first ring that changed. */
    private val arrives = total - first == news.countryIds.size && news.countryIds.size <= MOST_ARRIVALS
    val seconds: Float = if (arrives) FingerprintCelebration.SECONDS else 3.4f
    val contact: Float = if (arrives) FingerprintCelebration.CONTACT else 2.9f

    /** The piece without its new outer rings, for the time before the reveal; null when older rings change too. */
    fun before(home: FingerprintPose): FingerprintPose? = if (arrives) pose(0f, home) else null

    fun pose(at: Float, home: FingerprintPose): FingerprintPose =
        if (arrives) FingerprintCelebration.pose(at, first, total, home)
        else home.copy(
            count = mix(first.coerceAtLeast(1).toFloat(), total.toFloat(), phase(at, 0.3f, contact)),
            focusAmount = 0f, sheen = if (at > contact) (at - contact) / (seconds - contact) else -1f,
        )

    private companion object { const val MOST_ARRIVALS = 5 }
}
