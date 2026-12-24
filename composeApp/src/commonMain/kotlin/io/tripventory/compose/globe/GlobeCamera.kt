package io.tripventory.compose.globe

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.PI
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Orbit camera around a surface point. One model covers overview, follow, chase and scripted moves, so every
 * transition is a plain interpolation and never a camera swap.
 *
 * @property range distance from [target] to the eye in Earth radii.
 * @property headingDegrees compass direction pointing up on screen.
 * @property tiltDegrees 0 looks straight down; larger values lean back towards the horizon.
 */
@Immutable
internal data class GlobeCameraPose(
    val target: GlobeVector,
    val range: Double,
    val headingDegrees: Double = 0.0,
    val tiltDegrees: Double = 0.0,
) {
    fun coerced() = copy(
        range = range.coerceIn(MIN_RANGE, MAX_RANGE),
        headingDegrees = FlightJourneyEngine.normalizeBearing(headingDegrees),
        tiltDegrees = tiltDegrees.coerceIn(0.0, MAX_TILT),
    )

    companion object {
        /** About 250 km above the surface; the bundled outlines carry no useful detail below this. */
        const val MIN_RANGE = 0.04
        const val MAX_RANGE = 5.2
        const val MAX_TILT = 78.0

        /** The whole disc with a comfortable margin on the shorter viewport side. */
        const val OVERVIEW_RANGE = 2.95

        fun overview(center: GeoCoordinate) = GlobeCameraPose(GlobeVector.of(center), OVERVIEW_RANGE)

        /**
         * Pose at [t] between two poses. Long moves rise first and descend later, so the viewer keeps geographic
         * context instead of skimming the surface.
         */
        fun interpolate(from: GlobeCameraPose, to: GlobeCameraPose, t: Double): GlobeCameraPose {
            if (t <= 0.0) return from
            if (t >= 1.0) return to
            val angle = GlobeVector.angle(from.target, to.target)
            val base = exp(ln(from.range) + (ln(to.range) - ln(from.range)) * t)
            val cruise = min(OVERVIEW_RANGE, angle * 1.15)
            val hump = 4 * t * (1 - t)
            val range = if (cruise > base) base + (cruise - base) * hump * hump else base
            return GlobeCameraPose(
                target = GlobeVector.slerp(from.target, to.target, t),
                range = range,
                headingDegrees = FlightJourneyEngine.interpolateBearing(from.headingDegrees, to.headingDegrees, t),
                tiltDegrees = from.tiltDegrees + (to.tiltDegrees - from.tiltDegrees) * t,
            )
        }

        /**
         * Frame-rate independent exponential approach used while following a moving aircraft.
         * [halfLifeSeconds] is the time to cover half of the remaining distance.
         */
        fun approach(current: GlobeCameraPose, goal: GlobeCameraPose, dtSeconds: Double, halfLifeSeconds: Double): GlobeCameraPose {
            val k = 1 - 0.5.pow(dtSeconds / halfLifeSeconds)
            return GlobeCameraPose(
                target = GlobeVector.slerp(current.target, goal.target, k),
                range = exp(ln(current.range) + (ln(goal.range) - ln(current.range)) * k),
                headingDegrees = FlightJourneyEngine.interpolateBearing(current.headingDegrees, goal.headingDegrees, k),
                tiltDegrees = current.tiltDegrees + (goal.tiltDegrees - current.tiltDegrees) * k,
            )
        }
    }

    /** True once the remaining movement towards [goal] is below one pixel. */
    fun isCloseTo(goal: GlobeCameraPose, focalPx: Double): Boolean {
        val px = focalPx / range
        return GlobeVector.angle(target, goal.target) * px < 0.4 &&
            kotlin.math.abs(ln(range / goal.range)) < 6e-4 &&
            kotlin.math.abs(FlightJourneyEngine.signedAngleDelta(headingDegrees, goal.headingDegrees)) < 0.05 &&
            kotlin.math.abs(tiltDegrees - goal.tiltDegrees) < 0.05
    }
}

/**
 * Everything needed to project one frame: an immutable perspective camera for a viewport.
 * [opticalCenter] can sit off-centre so overlays never cover the subject.
 */
@Immutable
internal class GlobeView(
    val pose: GlobeCameraPose,
    val size: Size,
    val opticalCenter: Offset = Offset(size.width / 2, size.height / 2),
    /** Smaller side of the area left free by overlays; field of view is anchored to it. */
    referencePx: Float = min(size.width, size.height),
) {
    val focalPx: Double = focalFor(referencePx)
    val eye: GlobeVector
    val look: GlobeVector
    val right: GlobeVector
    val up: GlobeVector

    /** Eye distance from the Earth's centre. */
    val distance: Double

    /** `distance² - 1`, computed without cancellation when the eye is close to the surface. */
    val distanceSquaredMinusOne: Double
    val eyeDirection: GlobeVector

    init {
        val frame = GlobeTangentFrame(pose.target)
        val forward = frame.direction(pose.headingDegrees)
        val t = pose.tiltDegrees * GlobeVector.RAD
        eye = pose.target + (pose.target * cos(t) - forward * sin(t)) * pose.range
        look = (pose.target * -cos(t) + forward * sin(t)).normalized()
        right = (forward cross pose.target).normalized()
        up = (right cross look).normalized()
        distanceSquaredMinusOne = pose.range * pose.range + 2 * pose.range * cos(t)
        distance = sqrt(1 + distanceSquaredMinusOne)
        eyeDirection = eye * (1 / distance)
    }

    /** Angular radius of the visible cap around [eyeDirection], in radians. */
    val horizonAngle: Double = acos((1 / distance).coerceIn(-1.0, 1.0))

    /** Pixels per radian of surface at the closest visible point: the finest detail this frame can show. */
    val maxPixelsPerRadian: Double = focalPx / max(distance - 1, 1e-4)

    fun depth(p: GlobeVector): Double = (p - eye) dot look

    /** Screen position, or null when the point is behind the camera. Does not test occlusion. */
    fun project(p: GlobeVector): Offset? {
        val v = p - eye
        val depth = v dot look
        if (depth < 1e-5) return null
        val k = focalPx / depth
        return Offset(
            (opticalCenter.x + k * (v dot right)).toFloat(),
            (opticalCenter.y - k * (v dot up)).toFloat(),
        )
    }

    fun project(p: GeoCoordinate): Offset? = project(GlobeVector.of(p))

    /** True when a point on or above the surface is not hidden by the Earth. */
    fun isVisible(p: GlobeVector): Boolean {
        val r2 = p dot p
        if (r2 <= 1.0 + 1e-9) return (p dot eye) >= 1.0 - 1e-9
        val d = p - eye
        val a = d dot d
        val b = eye dot d
        val s = -b / a
        if (s <= 0 || s >= 1) return true
        return (eye + d * s).length >= 1.0
    }

    fun isVisible(p: GeoCoordinate): Boolean = isVisible(GlobeVector.of(p))

    /** Surface point under a screen position, or null when the ray misses the Earth. */
    fun unproject(at: Offset): GlobeVector? {
        val dir = (look * focalPx + right * (at.x - opticalCenter.x).toDouble() - up * (at.y - opticalCenter.y).toDouble()).normalized()
        val b = eye dot dir
        val disc = b * b - distanceSquaredMinusOne
        if (disc < 0 || b > 0) return null
        return (eye + dir * (-b - sqrt(disc))).normalized()
    }

    companion object {
        /** A long-lens look: flat enough to read geography, deep enough to feel like a sphere. */
        const val FIELD_OF_VIEW_DEGREES = 36.0

        fun focalFor(referencePx: Float): Double =
            (referencePx.coerceAtLeast(1f) / 2) / tan(FIELD_OF_VIEW_DEGREES * GlobeVector.RAD / 2)
    }
}

/** Viewport facts shared by framing and drawing. [safe] is the part not covered by overlays, in pixels. */
@Immutable
internal data class GlobeViewport(val size: Size, val safe: Rect = Rect(Offset.Zero, size)) {
    val isUsable: Boolean get() = size.width > 1 && size.height > 1 && safe.width > 1 && safe.height > 1

    fun view(pose: GlobeCameraPose): GlobeView {
        // Leaning back, the horizon needs room above the subject, so the subject moves below the middle.
        val lean = (pose.tiltDegrees / GlobeCameraPose.MAX_TILT).coerceIn(0.0, 1.0).toFloat()
        val center = Offset(safe.center.x, safe.center.y + safe.height * 0.12f * lean * lean)
        return GlobeView(pose, size, center, min(safe.width, safe.height))
    }
}

internal object GlobeFraming {
    /**
     * Closest pose that keeps every point of a route inside the safe area. Routes spanning more than the visible
     * hemisphere fall back to the full disc centred on the route.
     */
    fun fit(points: List<GlobeVector>, viewport: GlobeViewport, minRange: Double = 0.16): GlobeCameraPose? {
        val (center, radius) = GlobeVector.boundingCap(points) ?: return null
        if (!viewport.isUsable) return GlobeCameraPose(center, GlobeCameraPose.OVERVIEW_RANGE)
        fun poseAt(range: Double) = GlobeCameraPose(center, range, tiltDegrees = tiltFor(range))
        if (radius > 1.05) return poseAt(GlobeCameraPose.OVERVIEW_RANGE)
        val safe = viewport.safe
        val inner = Rect(
            safe.left + safe.width * 0.07f, safe.top + safe.height * 0.08f,
            safe.right - safe.width * 0.07f, safe.bottom - safe.height * 0.08f,
        )
        fun fits(range: Double): Boolean {
            val view = viewport.view(poseAt(range))
            return points.all { p -> view.isVisible(p) && view.project(p)?.let(inner::contains) == true }
        }
        var low = minRange
        var high = GlobeCameraPose.OVERVIEW_RANGE
        if (fits(low)) return poseAt(low)
        if (!fits(high)) return poseAt(high)
        repeat(22) {
            val mid = sqrt(low * high)
            if (fits(mid)) high = mid else low = mid
        }
        return poseAt(high)
    }

    /** Short routes lean back slightly so a regional view still reads as a globe, not as a flat map. */
    private fun tiltFor(range: Double): Double {
        val closeness = 1 - ((range - 0.3) / 1.3).coerceIn(0.0, 1.0)
        return 34.0 * closeness * closeness * (3 - 2 * closeness)
    }

    fun follow(position: GlobeVector, current: GlobeCameraPose, userRange: Double?): GlobeCameraPose =
        GlobeCameraPose(position, userRange ?: current.range.coerceIn(0.35, 0.8), headingDegrees = 0.0, tiltDegrees = 24.0)

    /** Behind and above the aircraft. [orbitDegrees] is the traveller's own rotation around it. */
    fun chase(position: GlobeVector, headingDegrees: Double, orbitDegrees: Double, tiltDegrees: Double, range: Double): GlobeCameraPose =
        GlobeCameraPose(position, range, FlightJourneyEngine.normalizeBearing(headingDegrees + orbitDegrees), tiltDegrees).coerced()

    const val CHASE_RANGE = 0.21
    const val CHASE_TILT = 61.0
}

/** One scripted camera stop. [holdMillis] keeps the pose still before the next move starts. */
@Immutable
internal data class GlobeCameraKey(val atMillis: Long, val pose: GlobeCameraPose, val holdMillis: Long = 0)

/**
 * Deterministic camera script: the pose depends only on the timestamp, never on a running animation, so the same
 * script gives identical interactive, still and exported frames.
 */
@Immutable
internal class GlobeCameraTimeline(keys: List<GlobeCameraKey>) {
    private val keys = keys.sortedBy { it.atMillis }

    init {
        require(this.keys.isNotEmpty()) { "A camera timeline needs at least one key" }
    }

    val durationMillis: Long get() = keys.last().let { it.atMillis + it.holdMillis }

    fun poseAt(millis: Long): GlobeCameraPose {
        val next = keys.indexOfFirst { it.atMillis > millis }
        if (next == 0) return keys.first().pose
        if (next < 0) return keys.last().pose
        val from = keys[next - 1]
        val to = keys[next]
        val start = from.atMillis + from.holdMillis
        if (millis <= start) return from.pose
        val t = (millis - start).toDouble() / (to.atMillis - start).coerceAtLeast(1)
        return GlobeCameraPose.interpolate(from.pose, to.pose, ease(t))
    }

    companion object {
        /** Quintic ease: zero velocity and acceleration at both ends, so moves start and land without a jolt. */
        fun ease(t: Double): Double {
            val x = t.coerceIn(0.0, 1.0)
            return x * x * x * (x * (x * 6 - 15) + 10)
        }
    }
}

/** Interactive drag: rotates the globe so the grabbed surface keeps up with the finger. */
internal object GlobeGestures {
    fun drag(view: GlobeView, dx: Float, dy: Float): GlobeCameraPose {
        val pose = view.pose
        val radiansPerPx = min(pose.range / view.focalPx, 0.012)
        val h = pose.headingDegrees * GlobeVector.RAD
        val east = (-dx * cos(h) + dy * sin(h)) * radiansPerPx
        val north = (dy * cos(h) + dx * sin(h)) * radiansPerPx
        val here = pose.target
        val latitude = asin(here.z.coerceIn(-1.0, 1.0))
        val longitude = kotlin.math.atan2(here.y, here.x)
        val limit = 88.5 * GlobeVector.RAD
        val newLat = (latitude + north).coerceIn(-limit, limit)
        val newLon = longitude + east / max(cos(latitude), 0.22)
        val wrapped = kotlin.math.atan2(sin(newLon), cos(newLon))
        return pose.copy(target = GlobeVector.of(newLat * 180 / PI, wrapped * 180 / PI))
    }

    /** From far away a leaning camera would push the globe off screen, so the lean relaxes with distance. */
    fun maxTilt(range: Double): Double = GlobeCameraPose.MAX_TILT * (1 - ((range - 0.35) / 1.5).coerceIn(0.0, 1.0))

    fun zoom(pose: GlobeCameraPose, factor: Double): GlobeCameraPose =
        pose.copy(range = pose.range / factor.coerceIn(0.2, 5.0)).coerced()
}
