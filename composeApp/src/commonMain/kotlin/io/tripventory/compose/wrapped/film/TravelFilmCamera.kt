package io.tripventory.compose.wrapped.film

import io.tripventory.compose.globe.GlobeArc
import io.tripventory.compose.globe.GlobeCameraPose
import io.tripventory.compose.globe.GlobeCameraTimeline
import io.tripventory.compose.globe.GlobeTangentFrame
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.shared.domain.wrapped.TravelFilmBeat
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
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
    private class Rough(val target: GlobeVector, val logRange: Double, val tilt: Double)
    private class Stop(val from: GlobeVector, val to: GlobeVector, val range: Double, private val arc: GlobeArc?) {
        /** On the ground below the drawn route, which may lead far away from the direct line. */
        fun at(progress: Double): GlobeVector = arc?.at(progress)?.normalized() ?: GlobeVector.slerp(from, to, progress)
        val angle: Double get() = arc?.angle ?: GlobeVector.angle(from, to)
    }

    private val beats = timeline.beats
    private val stops: List<Stop> = stops()
    private val kind = timeline.film.highlight?.kind
    /** One airport or one route: the camera holds the whole network and the journeys move through the picture. */
    private val still = kind == TravelFilmHighlightKind.TOP_AIRPORT || kind == TravelFilmHighlightKind.TOP_ROUTE
    /** All kilometres of a year: the camera stays far away and only leans towards the traveller. */
    private val wide = kind == TravelFilmHighlightKind.DISTANCE
    /** The whole globe of a highlight is a little smaller: its headline has two lines. */
    private val farthest = if (kind == null) FINALE_RANGE else STORY_FINALE_RANGE
    private val overview: GlobeVector
    private val finaleRange: Double
    /** Degrees per second; the closer the camera, the slower the ground may move. */
    private val finaleDrift: Double
    private val wideTargets: List<GlobeVector>
    private val poses: Array<GlobeCameraPose>
    private val steady: List<GlobeCameraPose> = stops.map { stop ->
        GlobeCameraPose(stop.at(0.5), (0.5 + stop.angle * 1.55).coerceAtMost(FINALE_RANGE), tiltDegrees = 0.0)
    }

    init {
        val micros = 1_000_000.0 / TravelFilmTimeline.FPS
        val margin = WINDOW
        val (centre, range) = finaleFrame()
        overview = centre
        finaleRange = range
        finaleDrift = FINALE_DEGREES_PER_SECOND * if (range == farthest) 1.0 else 0.5 * range / FINALE_RANGE
        wideTargets = if (wide && stops.isNotEmpty()) wideTargets(timeline.totalFrames + 2 * margin) { (it - margin) * micros } else emptyList()
        val rough = Array(timeline.totalFrames + 2 * margin) { rough((it - margin) * micros) }
        var forward: GlobeVector? = null
        poses = Array(timeline.totalFrames) { n ->
            var target = GlobeVector(0.0, 0.0, 0.0)
            var logRange = 0.0
            var tilt = 0.0
            for (k in -margin..margin) {
                val sample = rough[n + margin + k]
                val w = WEIGHTS[k + margin]
                target += sample.target * w
                logRange += sample.logRange * w
                tilt += sample.tilt * w
            }
            val at = target.normalized(rough[n + margin].target)
            val frame = GlobeTangentFrame(at)
            val seconds = n.toDouble() / TravelFilmTimeline.FPS
            val calm = GlobeCameraTimeline.ease((n * micros - timeline.journeyEndMicros) / timeline.timing.zoomOutMicros)
            val wanted = SWAY_DEGREES * sin(seconds * 0.8) * (1 - calm)
            val carried = forward?.let { it - at * (it dot at) }?.takeIf { it.length > 1e-6 }?.normalized()
            var heading = if (carried == null) wanted else atan2(carried dot frame.east, carried dot frame.north) * GlobeVector.DEG
            // "North up" loses its meaning at the pole, so the picture turns back only once the camera has left it.
            val latitudeWeight = (kotlin.math.sqrt(max(0.0, 1 - at.z * at.z)) * 1.6 - 0.35).coerceIn(0.0, 1.0)
            heading += FlightJourneyEngine.signedAngleDelta(heading, wanted) * (1 - exp(-latitudeWeight / (TravelFilmTimeline.FPS * UPRIGHT_SECONDS)))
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

    val finalePose: GlobeCameraPose = GlobeCameraPose(overview, finaleRange)

    private fun rough(micros: Double): Rough {
        val timing = timeline.timing
        val drift = micros / 1_000_000
        if (stops.isEmpty()) return Rough(turn(overview, drift * 4), ln(FINALE_RANGE), 0.0)
        val first = beats.first()
        val end = turn(overview, (micros - timeline.finaleMicros) / 1_000_000 * finaleDrift)
        if (still) {
            val t = GlobeCameraTimeline.ease(micros / first.startMicros)
            return Rough(turn(end, (1 - t) * -20 * finaleRange / FINALE_RANGE), ln(FINALE_RANGE) + (ln(finaleRange) - ln(FINALE_RANGE)) * t, 0.0)
        }
        if (wide) {
            val at = wideTargets[(micros * TravelFilmTimeline.FPS / 1_000_000).roundToInt() + WINDOW]
            val t = GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros) / timing.zoomOutMicros)
            return Rough(GlobeVector.slerp(at, end, t), ln(WIDE_RANGE) + (ln(finaleRange) - ln(WIDE_RANGE)) * t, 0.0)
        }
        if (micros < first.startMicros) {
            val t = GlobeCameraTimeline.ease(micros / first.startMicros)
            return Rough(turn(stops.first().from, (1 - t) * -34), ln(2.5) + (ln(stops.first().range) - ln(2.5)) * t, tiltFor(stops.first().range) * t)
        }
        if (micros >= timeline.journeyEndMicros) {
            val t = GlobeCameraTimeline.ease((micros - timeline.journeyEndMicros) / timing.zoomOutMicros)
            val last = stops.last()
            return Rough(GlobeVector.slerp(last.to, end, t), ln(last.range) + (ln(finaleRange) - ln(last.range)) * t, tiltFor(last.range) * (1 - t))
        }
        val beat = timeline.beatAt(micros.toLong()) ?: first
        val stop = stops[beat.index]
        if (micros <= beat.endMicros) {
            val p = (micros - beat.startMicros) / (beat.endMicros - beat.startMicros)
            // A still frame would look like an error, so a leg without a route keeps drifting where the camera is.
            val target = turn(stop.at(cameraProgress(p)), if (beat.leg.hasRoute) 0.0 else 3 * sin(p * PI))
            return Rough(target, ln(stop.range), tiltFor(stop.range))
        }
        val next = stops[beat.index + 1]
        val until = beats[beat.index + 1].startMicros
        val t = (micros - beat.endMicros) / (until - beat.endMicros)
        val s = t * t * (3 - 2 * t)
        val angle = GlobeVector.angle(stop.to, next.from)
        val range = max(exp(ln(stop.range) + (ln(next.range) - ln(stop.range)) * s), min(2.1, angle * 1.1) * 4 * s * (1 - s))
        return Rough(GlobeVector.slerp(stop.to, next.from, s), ln(range), tiltFor(range))
    }

    /** Frames both ends of a short hop and lets the camera travel along a long one. */
    private fun rangeFor(angle: Double) = min(0.30 + angle * 2.2, 0.50 + angle * 0.72).coerceAtMost(1.55)
    private fun tiltFor(range: Double) = 34.0 - 22.0 * ((range - 0.5) / 1.1).coerceIn(0.0, 1.0)

    private fun stops(): List<Stop> {
        val known = beats.map { it.leg.from.vector() to it.leg.to.vector() }
        val fallback = known.firstNotNullOfOrNull { it.first ?: it.second } ?: GlobeVector.of(20.0, 12.0)
        var at = fallback
        return beats.mapIndexed { i, _ ->
            val (from, to) = known[i]
            // The nearest known picture: the other end of this leg, or wherever the camera already is.
            val start = from ?: to ?: at
            val end = to ?: from ?: at
            at = end
            arcs[i].let { Stop(start, end, rangeFor(it?.angle ?: GlobeVector.angle(start, end)), it) }
        }
    }

    /** The last picture: the whole globe for a year, and for a highlight as close as its places allow. */
    private fun finaleFrame(): Pair<GlobeVector, Double> {
        val whole = overviewCentre()
        if (kind == null || wide || stops.isEmpty()) return whole to farthest
        val hub = timeline.film.highlight?.places?.firstOrNull()?.vector()
        val centre = when (kind) {
            TravelFilmHighlightKind.LONGEST_FLIGHT, TravelFilmHighlightKind.TOP_ROUTE -> stops.first().at(0.5)
            TravelFilmHighlightKind.TOP_AIRPORT -> hub ?: whole
            else -> places().let { all -> all.fold(GlobeVector(0.0, 0.0, 0.0)) { a, b -> a + b }.normalized(whole) }
        }
        val reach = stops.maxOf { stop -> (0..8).maxOf { GlobeVector.angle(centre, stop.at(it / 8.0)) } }
        val range = 0.45 + reach * 3.4
        // Too far apart for a closer picture: the side of the Earth with most of the places, as in the film of the year.
        if (range >= farthest) return (if (stops.size == 1 || still) centre else whole) to farthest
        return centre to range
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
        val all = places()
        if (all.isEmpty()) return GlobeVector.of(18.0, 12.0)
        val near = cos(65 * GlobeVector.RAD)
        val sample = all.filterIndexed { i, _ -> i % (all.size / 200 + 1) == 0 }
        val best = sample.maxBy { c -> sample.count { it dot c > near } }
        val centre = sample.filter { it dot best > near }.fold(GlobeVector(0.0, 0.0, 0.0)) { a, b -> a + b }.normalized(best).toCoordinate()
        return GlobeVector.of(centre.latitude.coerceIn(-28.0, 34.0), centre.longitude)
    }

    private fun turn(v: GlobeVector, degrees: Double) =
        if (abs(degrees) < 1e-9) v else GlobeVector.rotate(v, GlobeVector.NORTH, degrees * GlobeVector.RAD)

    companion object {
        const val FINALE_RANGE = 3.5
        const val STORY_FINALE_RANGE = 3.9
        const val FINALE_DEGREES_PER_SECOND = 3.2
        const val WIDE_RANGE = 2.9
        private const val SWAY_DEGREES = 5.0
        private const val UPRIGHT_SECONDS = 0.26

        /** Half the smoothing window in frames. It is longer than a gap, which is why the camera never stops between legs. */
        private const val WINDOW = 13
        private val WEIGHTS = DoubleArray(2 * WINDOW + 1) { exp(-0.5 * ((it - WINDOW) / 5.6).let { x -> x * x }) }.let { w -> val sum = w.sum(); DoubleArray(w.size) { w[it] / sum } }

        /** Part of the way covered by the traveller; it leaves and arrives softly but never stands still. */
        fun travelProgress(p: Double): Double = p.coerceIn(0.0, 1.0).let { 0.45 * it + 0.55 * it * it * (3 - 2 * it) }
        private fun cameraProgress(p: Double): Double = travelProgress(p)

        fun progress(beat: TravelFilmBeat, micros: Long): Double =
            travelProgress((micros - beat.startMicros).toDouble() / (beat.endMicros - beat.startMicros))
    }
}
