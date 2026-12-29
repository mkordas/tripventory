package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import io.tripventory.compose.globe.GlobeArc
import io.tripventory.compose.globe.GlobeCameraPose
import io.tripventory.compose.globe.GlobeCameraTimeline
import io.tripventory.compose.globe.GlobeCoasts
import io.tripventory.compose.globe.GlobeTangentFrame
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.shared.domain.wrapped.TravelFilmBeat
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

internal fun TravelFilmPoint.vector(): GlobeVector? = coordinate?.let(GlobeVector::of)

/**
 * The scripted camera: one pose for every frame, worked out once from the film axis. A rough path visits every place, a moving
 * average turns it into one continuous flight, and the picture's upright direction is carried along the path, so a route over the
 * Arctic never spins the globe.
 */
internal class TravelFilmCamera(private val timeline: TravelFilmTimeline, private val arcs: List<GlobeArc?>) {
    private class Rough(val target: GlobeVector, val logRange: Double)
    /** @param hop a way so short that both ends stay in the picture: the camera then moves less than the traveller. */
    private class Stop(val from: GlobeVector, val to: GlobeVector, val range: Double, private val arc: GlobeArc?, val hop: Boolean) {
        /** On the ground below the drawn route, which may lead far away from the direct line. */
        fun at(progress: Double): GlobeVector = arc?.at(progress)?.normalized() ?: GlobeVector.slerp(from, to, progress)
        fun camera(progress: Double): GlobeVector = at(if (hop) 0.5 + (progress - 0.5) * HOP_FOLLOW else progress)
        val angle: Double get() = arc?.angle ?: GlobeVector.angle(from, to)
    }

    private val beats = timeline.beats
    private val stops: List<Stop> = stops()
    private val kind = timeline.film.highlight?.kind
    /** One airport or one route: the camera holds the whole network and the journeys move through the picture. */
    private val still = kind == TravelFilmHighlightKind.TOP_AIRPORT || kind == TravelFilmHighlightKind.TOP_ROUTE
    /** All kilometres of a year: the camera stays far away and only leans towards the traveller. */
    private val wide = kind == TravelFilmHighlightKind.DISTANCE
    /** Keeps the drawn line across the picture instead of along it. */
    private val finaleHeading: Double
    private val overview: GlobeVector
    private val finaleRange: Double
    /** Degrees per second; the closer the camera, the slower the ground may move. */
    private val finaleDrift: Double
    private val wideTargets: List<GlobeVector>
    private val poses: Array<GlobeCameraPose>
    private val steady: List<GlobeCameraPose> = stops.map { stop ->
        if (stop.hop) GlobeCameraPose(stop.at(0.5), stop.range, tiltDegrees = tiltFor(stop.range)) else
        GlobeCameraPose(stop.at(0.5), (0.5 + stop.angle * 1.55).coerceAtMost(STEADY_RANGE), tiltDegrees = 0.0)
    }

    init {
        val micros = 1_000_000.0 / TravelFilmTimeline.FPS
        val margin = WINDOW
        val (centre, closest) = finaleFrame()
        val fitted = if (kind?.oneFlight == true && stops.isNotEmpty()) withBothEnds(centre, closest) else null
        val range = fitted?.first ?: closest
        overview = centre
        finaleRange = range
        finaleHeading = fitted?.second ?: finaleHeading()
        // Both ends of a single flight stand near the edge of the disc, and a turning Earth would carry one of them away.
        finaleDrift = if (kind?.oneFlight == true) 0.6 * (range / FINALE_RANGE).coerceAtMost(1.0) else FINALE_DEGREES_PER_SECOND * (range / FINALE_RANGE).coerceAtMost(1.0)
        wideTargets = if (wide && stops.isNotEmpty()) wideTargets(timeline.totalFrames + 2 * margin) { (it - margin) * micros } else emptyList()
        val rough = Array(timeline.totalFrames + 2 * margin) { rough((it - margin) * micros) }
        val ranges = if (still || wide) DoubleArray(rough.size) { rough[it].logRange } else reachable(DoubleArray(rough.size) { rough[it].logRange })
        var forward: GlobeVector? = null
        poses = Array(timeline.totalFrames) { n ->
            var target = GlobeVector(0.0, 0.0, 0.0)
            var logRange = 0.0
            var tilt = 0.0
            for (k in -margin..margin) {
                val sample = rough[n + margin + k]
                val w = WEIGHTS[k + margin]
                target += sample.target * w
                logRange += ranges[n + margin + k] * w
                tilt += tiltFor(exp(ranges[n + margin + k])) * w
            }
            val at = target.normalized(rough[n + margin].target)
            val frame = GlobeTangentFrame(at)
            val seconds = n.toDouble() / TravelFilmTimeline.FPS
            val calm = settled(n * micros)
            val wanted = SWAY_DEGREES * sin(seconds * 0.8) * (1 - calm) + finaleHeading * calm
            val carried = forward?.let { it - at * (it dot at) }?.takeIf { it.length > 1e-6 }?.normalized()
            var heading = if (carried == null) wanted else atan2(carried dot frame.east, carried dot frame.north) * GlobeVector.DEG
            // "North up" loses its meaning at the pole, so the picture turns back only once the camera has left it.
            val latitudeWeight = (kotlin.math.sqrt(max(0.0, 1 - at.z * at.z)) * 1.6 - 0.35).coerceIn(0.0, 1.0)
            // The last picture of one flight has a planned heading, also over the pole.
            val upright = if (kind?.oneFlight == true) max(latitudeWeight, calm) else latitudeWeight
            heading += FlightJourneyEngine.signedAngleDelta(heading, wanted) * (1 - exp(-upright / (TravelFilmTimeline.FPS * UPRIGHT_SECONDS)))
            forward = frame.direction(heading)
            GlobeCameraPose(at, exp(logRange), FlightJourneyEngine.normalizeBearing(heading), tilt)
        }
    }

    /** Any moment, also between two prepared poses: exports at another rate and the shutter of the motion blur need that. */
    fun poseAt(micros: Double): GlobeCameraPose {
        val at = (micros * TravelFilmTimeline.FPS / 1_000_000).coerceIn(0.0, poses.lastIndex.toDouble())
        val a = poses[at.toInt()]
        val t = at - at.toInt()
        if (t < 1e-4) return a
        val b = poses[at.toInt() + 1]
        return GlobeCameraPose(GlobeVector.slerp(a.target, b.target, t), exp(ln(a.range) + (ln(b.range) - ln(a.range)) * t),
            FlightJourneyEngine.normalizeBearing(a.headingDegrees + FlightJourneyEngine.signedAngleDelta(a.headingDegrees, b.headingDegrees) * t),
            a.tiltDegrees + (b.tiltDegrees - a.tiltDegrees) * t)
    }

    /** Reduced motion: one still frame for every leg, showing both ends, and a still globe before and after. */
    fun steadyPoseAt(micros: Long): GlobeCameraPose {
        val beat = timeline.beatAt(micros)
        return when {
            micros >= timeline.journeyEndMicros + timeline.timing.labelMinMicros || steady.isEmpty() || still || wide -> finalePose
            else -> steady[beat?.index ?: 0]
        }
    }

    /** True when the camera comes so low that the coasts of islands are drawn. */
    val low: Boolean = stops.any { it.range < GlobeCoasts.FROM }

    val finalePose: GlobeCameraPose = GlobeCameraPose(overview, finaleRange, FlightJourneyEngine.normalizeBearing(finaleHeading), tiltFor(finaleRange))

    /**
     * 1 while the picture is composed like the last one and 0 while the camera follows a journey. The film also opens on its last
     * picture: played in a loop, it cuts from the Earth to the same Earth.
     */
    fun settled(micros: Double): Double {
        if (still || wide || stops.isEmpty()) return 1.0
        return max(1 - GlobeCameraTimeline.ease(micros / beats.first().startMicros), GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros) / timeline.timing.zoomOutMicros))
    }

    /** While the camera follows a journey its ground is in the middle; in a composed picture the Earth rises from below and leaves the sky to the words. */
    fun view(size: Size, micros: Long, reduced: Boolean): GlobeView {
        val composed = when {
            !reduced -> settled(micros.toDouble())
            still || wide || micros >= timeline.journeyEndMicros + timeline.timing.labelMinMicros -> 1.0
            else -> 0.0
        }
        val middle = JOURNEY_CENTRE + ((when (kind) { TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT -> FLIGHT_CENTRE; TravelFilmHighlightKind.TOP_ROUTE -> ROUTE_CENTRE; TravelFilmHighlightKind.TOP_AIRPORT -> AIRPORT_CENTRE; else -> FINALE_CENTRE }) - JOURNEY_CENTRE) * composed
        return GlobeView(if (reduced) steadyPoseAt(micros) else poseAt(micros.toDouble()), size, Offset(size.width / 2, (size.height * middle).toFloat()))
    }

    private fun rough(micros: Double): Rough {
        val timing = timeline.timing
        val drift = micros / 1_000_000
        if (stops.isEmpty()) return Rough(turn(overview, drift * 4), ln(FINALE_RANGE))
        val first = beats.first()
        val end = turn(overview, (micros - timeline.finaleMicros) / 1_000_000 * finaleDrift)
        if (still) {
            val t = GlobeCameraTimeline.ease(micros / first.startMicros)
            val range = exp(ln(DIVE_RANGE) + (ln(finaleRange) - ln(DIVE_RANGE)) * t)
            return Rough(turn(end, (1 - t) * -16), ln(range))
        }
        if (wide) {
            val at = wideTargets[(micros * TravelFilmTimeline.FPS / 1_000_000).roundToInt() + WINDOW]
            val t = GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros) / timing.zoomOutMicros)
            return Rough(GlobeVector.slerp(at, end, t), ln(finaleRange))
        }
        if (micros < first.startMicros) {
            val t = GlobeCameraTimeline.ease(micros / first.startMicros)
            val range = exp(ln(finaleRange) + (ln(stops.first().range) - ln(finaleRange)) * t)
            return Rough(GlobeVector.slerp(turn(overview, -6.0), stops.first().from, t), ln(range))
        }
        if (micros >= timeline.journeyEndMicros) {
            val t = GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros) / timing.zoomOutMicros)
            val last = stops.last()
            val range = exp(ln(last.range) + (ln(finaleRange) - ln(last.range)) * t)
            return Rough(GlobeVector.slerp(last.to, end, t), ln(range))
        }
        val beat = timeline.beatAt(micros.toLong()) ?: first
        val stop = stops[beat.index]
        if (micros <= beat.endMicros) {
            val p = (micros - beat.startMicros) / (beat.endMicros - beat.startMicros)
            // A still frame would look like an error, so a leg without a route keeps drifting where the camera is.
            val along = progress(beat, micros.toLong())
            val target = turn(stop.camera(along), if (beat.leg.hasRoute) 0.0 else 3 * sin(p * PI))
            // Towards a crossing the camera is already low at the end of a flight, and it stays low while the next flight takes off.
            val before = stops.getOrNull(beat.index - 1)?.range ?: stop.range
            val after = stops.getOrNull(beat.index + 1)?.range ?: stop.range
            val takeoff = if (before < stop.range) (1 - GlobeCameraTimeline.ease(p / 0.5)) * (ln(before) - ln(stop.range)) else 0.0
            val landing = if (after < stop.range) (1 - GlobeCameraTimeline.ease((1 - p) / 0.25)) * (ln(after) - ln(stop.range)) else 0.0
            return Rough(target, ln(stop.range) + min(takeoff, landing))
        }
        val next = stops[beat.index + 1]
        val until = beats[beat.index + 1].startMicros
        val t = (micros - beat.endMicros) / (until - beat.endMicros)
        val s = t * t * (3 - 2 * t)
        val start = stop.camera(1.0)
        val goal = next.camera(0.0)
        return Rough(GlobeVector.slerp(start, goal, s), ln(max(min(stop.range, next.range), min(2.1, GlobeVector.angle(start, goal) * 1.1) * 4 * s * (1 - s))))
    }

    /**
     * The lowest way that never climbs or descends faster than the eye can follow: wherever a leg needs height, the camera is up in
     * time, and it goes down only afterwards.
     */
    private fun reachable(goals: DoubleArray): DoubleArray {
        val step = (CLIMB / timeline.pace).coerceIn(CLIMB, FASTEST_CLIMB)
        for (i in 1 until goals.size) goals[i] = max(goals[i], goals[i - 1] - step)
        for (i in goals.size - 2 downTo 0) goals[i] = max(goals[i], goals[i + 1] - step)
        return goals
    }

    /** Frames both ends of a short way and lets the camera travel along a long one. */
    private fun rangeFor(angle: Double, leg: TravelFilmLeg): Double {
        val usual = min(CLOSEST_RANGE + angle * 5.5, min(0.30 + angle * 2.2, 0.50 + angle * 0.72)).coerceAtMost(1.55)
        if (!isHop(angle, leg)) return usual
        return (angle * HOP_FRAMING).coerceIn(LOWEST_RANGE, usual)
    }
    private fun isHop(angle: Double, leg: TravelFilmLeg) = angle > 0 && (leg.crossing && angle < LONGEST_CROSSING || leg.kind == TravelFilmKind.FLIGHT && angle < LONGEST_HOP) &&
        timeline.film.highlight?.kind?.oneFlight != true
    /** Low over the ground the camera looks ahead to the horizon; from afar it looks down. */
    private fun tiltFor(range: Double) = 11.0 * ((CLOSEST_RANGE - range) / 0.13).coerceIn(0.0, 1.0) + 50.0 + 5.0 * ((0.4 - range) / 0.2).coerceIn(0.0, 1.0) - 22.0 * ((range - 0.4) / 1.35).coerceIn(0.0, 1.0) - 18.0 * ((range - 1.75) / 1.0).coerceIn(0.0, 1.0)

    private fun stops(): List<Stop> {
        val known = beats.map { it.leg.from.vector() to it.leg.to.vector() }
        val fallback = known.firstNotNullOfOrNull { it.first ?: it.second } ?: GlobeVector.of(20.0, 12.0)
        var at = fallback
        val angles = beats.indices.map { i -> known[i].let { (from, to) -> arcs[i]?.angle ?: if (from != null && to != null) GlobeVector.angle(from, to) else 0.0 } }
        val ranges = beats.map { rangeFor(angles[it.index], it.leg) }
        return beats.mapIndexed { i, _ ->
            val (from, to) = known[i]
            // The nearest known picture: the other end of this leg, or wherever the camera already is.
            val start = from ?: to ?: at
            val end = to ?: from ?: at
            at = end
            Stop(start, end, ranges[i], arcs[i], isHop(angles[i], beats[i].leg))
        }
    }

    /** The last picture: the whole globe for a year, and for a highlight as close as its places allow. */
    private fun finaleFrame(): Pair<GlobeVector, Double> {
        val whole = overviewCentre()
        if (kind == null || wide || stops.isEmpty()) return whole to FINALE_RANGE
        val hub = timeline.film.highlight?.places?.firstOrNull()?.vector()
        val centre = when (kind) {
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.SINGLE_FLIGHT, TravelFilmHighlightKind.TOP_ROUTE -> stops.first().at(0.5)
            TravelFilmHighlightKind.TOP_AIRPORT -> hub ?: whole
            else -> places().let { all -> all.fold(GlobeVector(0.0, 0.0, 0.0)) { a, b -> a + b }.normalized(whole) }
        }
        val reach = stops.maxOf { stop -> (0..8).maxOf { GlobeVector.angle(centre, stop.at(it / 8.0)) } }
        // Places around half of the Earth or more have no common close picture.
        if (stops.size > 1 && !still && reach > 1.0) return whole to FINALE_RANGE
        // Far enough for both sides of the picture, near enough to feel the place: a domestic route fills the frame with one country.
        val range = (cos(reach) - 1 + sin(reach) / HALF_WIDTH).coerceAtLeast(CLOSEST_RANGE)
        if (stops.size == 1 || still) return centre to range.coerceAtMost(DIVE_RANGE)
        return if (range >= FINALE_RANGE) whole to FINALE_RANGE else centre to range
    }

    /**
     * Steps back from the only flight until both of its ends stand clear of the limb and of the sides of the picture, and gives
     * that range with its heading. Over a pole the usual heading can stand the line upright, so a few others are tried after it.
     */
    private fun withBothEnds(centre: GlobeVector, closest: Double): Pair<Double, Double>? {
        val ends = listOf(stops.first().from, stops.first().to)
        for (heading in listOf(finaleHeading(), 0.0, 30.0, -30.0, 58.0, -58.0)) {
            generateSequence(closest) { it * 1.06 }.takeWhile { it < FARTHEST_RANGE }.firstOrNull { range ->
                val pose = GlobeCameraPose(centre, range, FlightJourneyEngine.normalizeBearing(heading), tiltFor(range))
                val view = GlobeView(pose, PICTURE, Offset(PICTURE.width / 2, PICTURE.height * FLIGHT_CENTRE.toFloat()))
                ends.all { end -> view.isVisible(end) && view.project(end)?.let { it.x in 44f..316f && it.y in 268f..485f } == true }
            }?.let { return it to heading }
        }
        return null
    }

    private fun finaleHeading(): Double {
        if (kind?.oneFlight != true && kind != TravelFilmHighlightKind.TOP_ROUTE) return 0.0
        val stop = stops.first()
        val frame = GlobeTangentFrame(stop.at(0.5))
        val along = (stop.at(0.55) - stop.at(0.45)).let { atan2(it dot frame.east, it dot frame.north) * GlobeVector.DEG }
        // The line may run either way; the turn that keeps north nearest to the top wins, and it never turns the map on its side.
        val across = FlightJourneyEngine.signedAngleDelta(0.0, along - 70).let { if (abs(it) <= 90) it else FlightJourneyEngine.signedAngleDelta(0.0, it + 180) }
        return across.coerceIn(-58.0, 58.0)
    }

    private fun places(): List<GlobeVector> = beats.flatMap { listOfNotNull(it.leg.from.vector(), it.leg.to.vector()) }.distinct()

    /** Follows the traveller lazily and with a speed limit, so a year of short and long flights stays calm. */
    private fun wideTargets(count: Int, micros: (Int) -> Double): List<GlobeVector> {
        var at = turn(level(stops.first().from), -30.0)
        return List(count) { n ->
            val t = micros(n)
            val beat = timeline.beatAt(t.toLong()) ?: beats.first()
            val goal = level(stops[beat.index].at(((t - beat.startMicros) / (beat.endMicros - beat.startMicros)).coerceIn(0.0, 1.0)))
            val angle = GlobeVector.angle(at, goal)
            val step = min(angle * 0.05, 0.012)
            if (angle > 1e-6) at = GlobeVector.slerp(at, goal, step / angle)
            at
        }
    }

    /** Near the poles a globe seen from afar would tip over. */
    private fun level(v: GlobeVector): GlobeVector = v.toCoordinate().let { GlobeVector.of(it.latitude.coerceIn(-30.0, 38.0), it.longitude) }

    /** The side of the Earth with most of the journeys, kept near the equator so the finale reads as a whole globe. */
    private fun overviewCentre(): GlobeVector {
        val all = beats.flatMap { listOfNotNull(it.leg.from.vector(), it.leg.to.vector()) }
        if (all.isEmpty()) return GlobeVector.of(18.0, 12.0)
        val near = cos(42 * GlobeVector.RAD)
        val sample = all.filterIndexed { i, _ -> i % (all.size / 200 + 1) == 0 }
        // A place counts as often as it was used, so the picture shows the busiest side.
        val best = sample.maxBy { c -> sample.count { it dot c > near } }
        val centre = sample.filter { it dot best > near }.fold(GlobeVector(0.0, 0.0, 0.0)) { a, b -> a + b }.normalized(best).toCoordinate()
        return GlobeVector.of(centre.latitude.coerceIn(-28.0, 34.0), centre.longitude)
    }

    private fun turn(v: GlobeVector, degrees: Double) =
        if (abs(degrees) < 1e-9) v else GlobeVector.rotate(v, GlobeVector.NORTH, degrees * GlobeVector.RAD)

    companion object {
        /** The Earth is wider than the picture. */
        const val FINALE_RANGE = 1.75
        /** The whole disc, for the longest routes and as the start of a dive. */
        const val DIVE_RANGE = 2.75
        private const val STEADY_RANGE = 3.5
        private const val CLOSEST_RANGE = 0.17
        /** Range for the length of a hop: its line spans about half of the width. */
        private const val HOP_FRAMING = 2.7
        /** Part of the way of a hop that the camera follows. */
        private const val HOP_FOLLOW = 0.5
        /** About 350 km at sea and 190 km in the air. */
        private const val LONGEST_CROSSING = 0.055
        private const val LONGEST_HOP = 0.03
        /** Lower than a globe under a finger may go, because the drawn coasts still hold here. */
        const val LOWEST_RANGE = 0.0055
        /** Change of the logarithm of the range in one frame: at the usual pace, and at most in a full year. */
        private const val CLIMB = 0.045
        private const val FASTEST_CLIMB = 0.095
        /** Tangent of the half angle in which the finished routes have to fit. */
        private const val HALF_WIDTH = 0.26
        const val FINALE_DEGREES_PER_SECOND = 3.2
        /** Where the ground under the camera stands, as a part of the height of the picture. */
        private const val JOURNEY_CENTRE = 0.52
        private const val FINALE_CENTRE = 0.80
        /** Both ends of the line stay above the part of the picture that other apps cover. */
        private const val FLIGHT_CENTRE = 0.64
        private const val FARTHEST_RANGE = 4.5
        private val PICTURE = Size(360f, 640f)
        private const val AIRPORT_CENTRE = 0.71
        private const val ROUTE_CENTRE = 0.75
        private const val SWAY_DEGREES = 5.0
        private const val UPRIGHT_SECONDS = 0.26

        /** Half the smoothing window in frames. It is longer than a gap, which is why the camera never stops between legs. */
        private const val WINDOW = 13
        private val WEIGHTS = DoubleArray(2 * WINDOW + 1) { exp(-0.5 * ((it - WINDOW) / 5.6).let { x -> x * x }) }.let { w -> val sum = w.sum(); DoubleArray(w.size) { w[it] / sum } }

        /** Part of the way covered by the traveller; it leaves and arrives softly but never stands still. */
        fun travelProgress(p: Double): Double = p.coerceIn(0.0, 1.0).let { 0.45 * it + 0.55 * it * it * (3 - 2 * it) }

        fun progress(beat: TravelFilmBeat, micros: Long): Double =
            ((micros - beat.startMicros).toDouble() / (beat.endMicros - beat.startMicros)).let { travelProgress(it) }
    }
}
