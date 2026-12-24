package io.tripventory.compose.globe

import kotlin.math.max
import kotlin.math.min

/**
 * Cinematic script along a route, sampled by progress and never by a clock: the same route and progress always give
 * the same pose. Interactive replay, a still and a frame-by-frame export can therefore share it.
 *
 * Opens on the whole journey, moves in behind the aircraft, drifts around it over the middle, and rises again for
 * the arrival.
 */
internal class GlobeRouteFilm(private val overview: GlobeCameraPose, private val routeRadians: Double) {
    fun poseAt(progress: Double, position: GlobeVector, headingDegrees: Double): GlobeCameraPose {
        val p = progress.coerceIn(0.0, 1.0)
        // Long flights are watched from higher up, so the ground does not race past.
        val near = (0.20 + routeRadians * 0.16).coerceIn(0.20, 0.46)
        val orbit = -26 + 52 * GlobeCameraTimeline.ease(p)
        val close = GlobeFraming.chase(position, headingDegrees, orbit, 64.0, near)
        val inward = min(ramp(p, 0.02, 0.26), 1 - ramp(p, 0.78, 0.98))
        return GlobeCameraPose.interpolate(overview, close, inward)
    }

    private fun ramp(p: Double, start: Double, end: Double) = GlobeCameraTimeline.ease((p - start) / max(end - start, 1e-9))
}
