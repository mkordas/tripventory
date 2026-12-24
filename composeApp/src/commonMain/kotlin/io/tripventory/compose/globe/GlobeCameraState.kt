package io.tripventory.compose.globe

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

internal enum class GlobeCameraMode {
    /** The traveller moves the globe; nothing moves on its own except the end of a flick. */
    FREE,
    /** The whole subject in view. */
    FIT,
    OVERVIEW,
    FOLLOW,
    CHASE,
    /** A deterministic script decides the pose for every instant. */
    SCRIPT,
}

/**
 * Interactive camera. Owns the current pose and turns modes, gestures and elapsed time into the next one. It has no
 * clock of its own: [step] is driven by the canvas frame loop, or by a test with fixed time steps.
 */
@Stable
internal class GlobeCameraState(initial: GlobeCameraPose = GlobeCameraPose(GlobeVector.of(25.0, 10.0), GlobeCameraPose.OVERVIEW_RANGE)) {
    var pose: GlobeCameraPose by mutableStateOf(initial)
        private set

    /** Aircraft as drawn: turns and live position updates are eased, replay positions are exact. */
    var aircraft: GlobeAircraft? by mutableStateOf(null)
        private set

    /** True while frames must keep coming. A still globe draws nothing and uses no battery. */
    var isMoving: Boolean by mutableStateOf(false)
        private set

    /** Owned drag/pinch; keep moving detail during the gesture without running an idle frame clock. */
    var isInteracting: Boolean by mutableStateOf(false)
        private set

    fun beginInteraction() { isInteracting = true }

    fun endInteraction() { isInteracting = false }

    var mode: GlobeCameraMode = GlobeCameraMode.FIT
        private set

    var viewport: GlobeViewport by mutableStateOf(GlobeViewport(Size.Zero))
        private set

    private var from: GlobeCameraPose? = null
    private var elapsed = 0.0
    private var duration = 0.0
    private var started by mutableStateOf(false)

    /** False until the first pose is known, so no frame shows a wrong part of the world. */
    val isReady: Boolean get() = started
    private var velocity = Offset.Zero

    // The traveller's own adjustments, kept while the aircraft is tracked.
    private var orbit = 0.0
    private var chaseTilt = GlobeFraming.CHASE_TILT
    private var chaseRange = GlobeFraming.CHASE_RANGE
    private var followRange: Double? = null

    private var fitKey: Any? = null
    private var fitted: GlobeCameraPose? = null

    fun wake() {
        isMoving = true
    }

    /** Retire the previous motion; the next foreground frame uses the latest legitimate target. */
    fun pauseMotion() {
        velocity = Offset.Zero
        from = null
        elapsed = 0.0
        duration = 0.0
        isMoving = false
        endInteraction()
    }

    fun updateViewport(next: GlobeViewport) {
        if (next == viewport) return
        viewport = next
        // A new window size re-frames at once; animating a resize would look like lag.
        if (started) from = null
        wake()
    }

    fun select(next: GlobeCameraMode) {
        if (next == mode) return
        mode = next
        velocity = Offset.Zero
        orbit = 0.0
        chaseTilt = GlobeFraming.CHASE_TILT
        chaseRange = GlobeFraming.CHASE_RANGE
        followRange = null
        if (next == GlobeCameraMode.FREE) from = null else beginTransition()
        wake()
    }

    /** The traveller's hand always wins. Returns true when a tracking or framing mode ended because of it. */
    private fun takeOver(): Boolean {
        if (mode == GlobeCameraMode.FREE) return false
        mode = GlobeCameraMode.FREE
        from = null
        return true
    }

    private fun beginTransition() {
        from = pose
        elapsed = 0.0
        duration = -1.0
    }

    /**
     * Advances by [seconds]. [focus] is what [GlobeCameraMode.FIT] frames; [script] supplies the pose for
     * [GlobeCameraMode.SCRIPT]. Clears [isMoving] once nothing can change without new input.
     */
    fun step(
        seconds: Double,
        target: GlobeAircraft?,
        focus: List<GlobeVector>,
        reducedMotion: Boolean,
        easePosition: Boolean = true,
        script: GlobeCameraPose? = null,
    ) {
        if (reducedMotion) velocity = Offset.Zero
        val aircraftSettled = moveAircraft(seconds, target, reducedMotion, easePosition)
        if (!viewport.isUsable) {
            isMoving = false
            return
        }
        val goal = goal(focus, script)
        if (goal == null) {
            // A free globe needs no subject to be shown.
            if (mode == GlobeCameraMode.FREE) started = true
            val coasting = !reducedMotion && coast(seconds)
            isMoving = coasting || !aircraftSettled
            return
        }
        if (!started) {
            started = true
            if (reducedMotion) pose = goal else {
                // Opening move: a short settle towards the subject.
                pose = goal.copy(range = min(goal.range * 1.35, GlobeCameraPose.MAX_RANGE))
                beginTransition()
            }
        }
        val origin = from
        val settled = when {
            reducedMotion -> { from = null; pose = goal; true }
            origin != null -> {
                if (duration < 0) duration = transitionSeconds(origin, goal)
                elapsed += seconds
                val t = (elapsed / duration).coerceIn(0.0, 1.0)
                pose = GlobeCameraPose.interpolate(origin, goal, GlobeCameraTimeline.ease(t))
                if (t >= 1.0) from = null
                false
            }
            mode == GlobeCameraMode.FIT || mode == GlobeCameraMode.SCRIPT || mode == GlobeCameraMode.OVERVIEW -> { pose = goal; true }
            else -> {
                val next = GlobeCameraPose.approach(pose, goal, seconds, TRACKING_HALF_LIFE)
                val close = next.isCloseTo(goal, viewport.view(next).focalPx)
                pose = if (close) goal else next
                close
            }
        }
        isMoving = !settled || !aircraftSettled
    }

    private fun goal(focus: List<GlobeVector>, script: GlobeCameraPose?): GlobeCameraPose? {
        val subject = aircraft
        return when (mode) {
            GlobeCameraMode.FREE -> if (started) null else fit(focus)
            GlobeCameraMode.SCRIPT -> script ?: fit(focus)
            GlobeCameraMode.FOLLOW -> if (subject == null) fit(focus) else GlobeFraming.follow(subject.position, from ?: pose, followRange)
            GlobeCameraMode.CHASE -> if (subject == null) fit(focus) else
                GlobeFraming.chase(subject.position, subject.headingDegrees, orbit, chaseTilt, chaseRange)
            GlobeCameraMode.FIT -> fit(focus)
            GlobeCameraMode.OVERVIEW -> fit(focus)?.copy(range = GlobeCameraPose.OVERVIEW_RANGE, tiltDegrees = 0.0, headingDegrees = 0.0)
        }
    }

    private fun fit(focus: List<GlobeVector>): GlobeCameraPose? {
        val key = focus to viewport
        if (key != fitKey) {
            fitKey = key
            fitted = GlobeFraming.fit(focus, viewport) ?: GlobeCameraPose(pose.target, GlobeCameraPose.OVERVIEW_RANGE)
        }
        return fitted
    }

    private fun moveAircraft(seconds: Double, target: GlobeAircraft?, reducedMotion: Boolean, easePosition: Boolean): Boolean {
        val current = aircraft
        if (target == null || current == null || reducedMotion) {
            aircraft = target
            return true
        }
        val turn = FlightJourneyEngine.signedAngleDelta(current.headingDegrees, target.headingDegrees)
        val k = 1 - 0.5.pow(seconds / TURN_HALF_LIFE)
        val heading = if (abs(turn) < 0.1) target.headingDegrees else FlightJourneyEngine.normalizeBearing(current.headingDegrees + turn * k)
        val apart = GlobeVector.angle(current.position, target.position)
        // A jump across the map is a different moment, not a movement to act out.
        val position = if (!easePosition || apart < 2e-5 || apart > 0.35) target.position else
            GlobeVector.slerp(current.position, target.position, 1 - 0.5.pow(seconds / POSITION_HALF_LIFE))
        val next = target.copy(position = position, headingDegrees = heading)
        aircraft = next
        return next == target
    }

    private fun coast(seconds: Double): Boolean {
        if (hypot(velocity.x, velocity.y) < 12f) {
            velocity = Offset.Zero
            return false
        }
        pose = GlobeGestures.drag(viewport.view(pose), velocity.x * seconds.toFloat(), velocity.y * seconds.toFloat())
        velocity *= 0.5.pow(seconds / COAST_HALF_LIFE).toFloat()
        return true
    }

    /**
     * Finger or mouse drag in pixels. Around a chased aircraft it orbits; everywhere else it turns the globe and ends
     * the current mode, which is reported by returning true.
     */
    fun drag(dx: Float, dy: Float): Boolean {
        if (!viewport.isUsable || !started) return false
        velocity = Offset.Zero
        val ended = mode != GlobeCameraMode.CHASE && takeOver()
        if (mode == GlobeCameraMode.CHASE) {
            val degrees = 150.0 / min(viewport.size.width, viewport.size.height)
            orbit = FlightJourneyEngine.normalizeBearing(orbit - dx * degrees)
            chaseTilt = (chaseTilt - dy * degrees * 0.6).coerceIn(12.0, 74.0)
        } else {
            pose = GlobeGestures.drag(viewport.view(pose), dx, dy)
        }
        wake()
        return ended
    }

    fun release(velocityPx: Offset) {
        if (mode != GlobeCameraMode.FREE) return
        val speed = hypot(velocityPx.x, velocityPx.y)
        val limit = 3.2f * max(viewport.size.width, viewport.size.height)
        velocity = if (speed > limit) velocityPx * (limit / speed) else velocityPx
        wake()
    }

    /** Factor above 1 moves closer. While the aircraft is tracked only the distance changes and tracking continues. */
    fun zoom(factor: Double, anchor: Offset? = null): Boolean {
        if (!viewport.isUsable || !started || !factor.isFinite() || factor <= 0) return false
        var ended = false
        when (mode) {
            GlobeCameraMode.CHASE -> chaseRange = (chaseRange / factor).coerceIn(0.10, 0.9)
            GlobeCameraMode.FOLLOW -> followRange = ((followRange ?: pose.range) / factor).coerceIn(0.12, GlobeCameraPose.OVERVIEW_RANGE)
            else -> {
                ended = takeOver()
                val under = anchor?.let { viewport.view(pose).unproject(it) }
                val next = GlobeGestures.zoom(pose, factor)
                val closer = 1 - next.range / pose.range
                pose = next.copy(
                    target = if (under != null && closer > 0) GlobeVector.slerp(pose.target, under, closer) else pose.target,
                    tiltDegrees = min(next.tiltDegrees, GlobeGestures.maxTilt(next.range)),
                )
            }
        }
        wake()
        return ended
    }

    private companion object {
        const val TRACKING_HALF_LIFE = 0.11
        const val TURN_HALF_LIFE = 0.10
        const val POSITION_HALF_LIFE = 0.16
        const val COAST_HALF_LIFE = 0.24

        fun transitionSeconds(a: GlobeCameraPose, b: GlobeCameraPose): Double {
            val travel = GlobeVector.angle(a.target, b.target) / 1.6 + abs(ln(a.range / b.range)) / 3.0 + abs(a.tiltDegrees - b.tiltDegrees) / 200
            return 0.65 + 0.95 * min(travel, 1.0)
        }
    }
}
