package io.tripventory.shared.flight.preview

import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.isSunUp
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlinx.datetime.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

enum class PreviewSunWindowSide { LEFT, RIGHT }

data class PreviewSunPass(
    val distanceFraction: Double,
    val approximateUtc: Instant?,
    val point: GeoPoint,
    val courseDegrees: Double,
    val assumedHeightMeters: Double,
    val inDaylight: Boolean?,
)

data class PreviewSunEvent(
    val approximateUtc: Instant,
    val rising: Boolean,
    val bearingDegrees: Double,
    val windowSide: PreviewSunWindowSide?,
)

data class PreviewGlareInterval(
    val startUtc: Instant,
    val endUtc: Instant,
    val windowSide: PreviewSunWindowSide,
)

data class PreviewSunRoute(
    val assumedHeightMeters: Double,
    val sunriseSunsetEvents: List<PreviewSunEvent>,
    val glareIntervals: List<PreviewGlareInterval>,
)

object PreviewSun {
    private const val SAMPLE_INTERVAL_MS = 5 * 60_000L
    private const val BISECTION_STEPS = 10
    private const val MAX_ASSUMED_HEIGHT_M = 10_500.0
    private const val GLARE_MAX_ELEVATION_DEGREES = 25.0
    // Approximate UTC and moving course cannot support sub-degree window certainty.
    private const val WINDOW_ALIGNMENT_TOLERANCE_DEGREES = 1.0

    /**
     * Route-relative position and timing. For a catalogue sight pass, supply the
     * actual matched sight point; the route point is the default for ground-track
     * sampling only. The ground horizon is used at the sight, never aircraft height.
     */
    fun atPass(
        input: PreviewInput,
        distanceFraction: Double,
        sightPoint: GeoPoint? = null,
    ): PreviewSunPass {
        val fraction = distanceFraction.coerceIn(0.0, 1.0)
        val position = positionAt(input.geometry, fraction)
        val clock = PreviewClock.at(input.utcBounds, fraction)
        return PreviewSunPass(
            distanceFraction = fraction,
            approximateUtc = clock.approximateUtc,
            point = position.point,
            courseDegrees = position.courseDegrees,
            assumedHeightMeters = position.assumedHeightMeters,
            inDaylight = clock.approximateUtc?.let { isSunUp(sightPoint ?: position.point, it.toEpochMilliseconds()) },
        )
    }

    fun along(
        input: PreviewInput,
    ): PreviewSunRoute? {
        val bounds = input.utcBounds ?: return null
        if (bounds.arrivalUtc <= bounds.departureUtc) return null
        val startMs = bounds.departureUtc.toEpochMilliseconds()
        val endMs = bounds.arrivalUtc.toEpochMilliseconds()
        if (endMs <= startMs) return null
        val samples = buildList {
            add(startMs)
            val sampleCount = ceil((endMs - startMs).toDouble() / SAMPLE_INTERVAL_MS).toInt()
            for (step in 1 until sampleCount) add(startMs + step * SAMPLE_INTERVAL_MS)
            if (endMs > startMs) add(endMs)
        }

        val daylightSamples = samples.map { time ->
            val sample = RouteSample(time, fractionAt(startMs, endMs, time))
            val position = positionAt(input.geometry, sample.distanceFraction)
            sample to isSunUp(position.point, time, position.assumedHeightMeters)
        }
        val events = daylightChanges(input.geometry, daylightSamples)
            .map { (time, rising) ->
                val position = positionAt(input.geometry, fractionAt(startMs, endMs, time))
                val sun = FlightJourneyEngine.subsolarPoint(time)
                val bearing = Geodesic.initialBearingDegrees(position.point, GeoPoint(sun.latitude, sun.longitude))
                PreviewSunEvent(
                    approximateUtc = Instant.fromEpochMilliseconds(time),
                    rising = rising,
                    bearingDegrees = bearing,
                    windowSide = windowSide(position.courseDegrees, bearing),
                )
            }
            .distinctBy { it.approximateUtc to it.rising }

        val glareSamples = samples.map { time ->
            val sample = RouteSample(time, fractionAt(startMs, endMs, time))
            val position = positionAt(input.geometry, sample.distanceFraction)
            sample to glareState(position, time)
        }
        return PreviewSunRoute(
            assumedHeightMeters = positionAt(input.geometry, 0.5).assumedHeightMeters,
            sunriseSunsetEvents = events,
            glareIntervals = glareIntervals(input.geometry, glareSamples),
        )
    }

    private fun daylightChanges(
        geometry: List<PreviewPathPart>,
        samples: List<Pair<RouteSample, Boolean?>>,
    ): List<Pair<Long, Boolean>> {
        val changes = mutableListOf<Pair<Long, Boolean>>()
        for (index in 1 until samples.size) {
            val (lowTime, before) = samples[index - 1]
            val (highTime, after) = samples[index]
            if (before == null || after == null || before == after) continue
            if (differentParts(geometry, lowTime, highTime)) continue

            var low = lowTime
            var high = highTime
            repeat(BISECTION_STEPS) {
                val mid = sampleAt(low, high, low.timeMs + (high.timeMs - low.timeMs) / 2)
                if (sunUpAt(geometry, mid) == before) {
                    low = mid
                } else {
                    high = mid
                }
            }
            changes += high.timeMs to after
        }
        return changes
    }

    private fun sunUpAt(geometry: List<PreviewPathPart>, sample: RouteSample): Boolean? {
        val position = positionAt(geometry, sample.distanceFraction)
        return isSunUp(position.point, sample.timeMs, position.assumedHeightMeters)
    }

    private fun glareIntervals(
        geometry: List<PreviewPathPart>,
        samples: List<Pair<RouteSample, GlareState>>,
    ): List<PreviewGlareInterval> {
        val intervals = mutableListOf<PreviewGlareInterval>()
        var start: Long? = if (samples.first().second.active) samples.first().first.timeMs else null
        var side = samples.first().second.windowSide

        for (index in 1 until samples.size) {
            val (lowTime, before) = samples[index - 1]
            val (highTime, after) = samples[index]
            if (differentParts(geometry, lowTime, highTime)) {
                // A missing route part is not an observed solar transition.
                val intervalStart = start
                val intervalSide = side
                if (before.active && intervalStart != null && intervalSide != null && lowTime.timeMs > intervalStart) {
                    intervals += PreviewGlareInterval(
                        startUtc = Instant.fromEpochMilliseconds(intervalStart),
                        endUtc = Instant.fromEpochMilliseconds(lowTime.timeMs),
                        windowSide = intervalSide,
                    )
                }
                start = if (after.active) highTime.timeMs else null
                side = if (after.active) after.windowSide else null
                continue
            }
            if (before.active == after.active && before.windowSide == after.windowSide) continue

            var low = lowTime
            var high = highTime
            repeat(BISECTION_STEPS) {
                val mid = sampleAt(low, high, low.timeMs + (high.timeMs - low.timeMs) / 2)
                if (glareStateAt(geometry, mid) == before) {
                    low = mid
                } else {
                    high = mid
                }
            }
            if (before.active) {
                val intervalStart = start
                val intervalSide = side
                if (intervalStart != null && intervalSide != null && high.timeMs > intervalStart) {
                    intervals += PreviewGlareInterval(
                        startUtc = Instant.fromEpochMilliseconds(intervalStart),
                        endUtc = Instant.fromEpochMilliseconds(high.timeMs),
                        windowSide = intervalSide,
                    )
                }
            }
            if (after.active) {
                start = high.timeMs
                side = after.windowSide
            } else {
                start = null
                side = null
            }
        }

        val lastTime = samples.last().first.timeMs
        val lastState = samples.last().second
        val intervalStart = start
        val intervalSide = side
        if (lastState.active && intervalStart != null && intervalSide != null && lastTime > intervalStart) {
            intervals += PreviewGlareInterval(
                startUtc = Instant.fromEpochMilliseconds(intervalStart),
                endUtc = Instant.fromEpochMilliseconds(lastTime),
                windowSide = intervalSide,
            )
        }
        return intervals
    }

    private fun glareStateAt(geometry: List<PreviewPathPart>, sample: RouteSample): GlareState {
        val position = positionAt(geometry, sample.distanceFraction)
        return glareState(position, sample.timeMs)
    }

    private fun differentParts(geometry: List<PreviewPathPart>, low: RouteSample, high: RouteSample): Boolean =
        positionAt(geometry, low.distanceFraction).pathPartIndex != positionAt(geometry, high.distanceFraction).pathPartIndex

    private fun sampleAt(low: RouteSample, high: RouteSample, midTime: Long): RouteSample {
        val fractionRange = high.distanceFraction - low.distanceFraction
        val timeRange = (high.timeMs - low.timeMs).toDouble()
        val fraction = if (timeRange == 0.0) {
            low.distanceFraction
        } else {
            low.distanceFraction + fractionRange * ((midTime - low.timeMs) / timeRange)
        }
        return RouteSample(midTime, fraction)
    }

    private data class RoutePosition(
        val point: GeoPoint,
        val courseDegrees: Double,
        val assumedHeightMeters: Double,
        val pathPartIndex: Int,
    )

    private data class GlareState(
        val active: Boolean,
        val windowSide: PreviewSunWindowSide?,
    )

    private data class RouteSample(
        val timeMs: Long,
        val distanceFraction: Double,
    )

    private data class Segment(
        val start: GeoPoint,
        val end: GeoPoint,
        val lengthMeters: Double,
        val startDistanceMeters: Double,
        val pathPartIndex: Int,
    )

    private fun positionAt(geometry: List<PreviewPathPart>, fraction: Double): RoutePosition {
        val segments = geometry.flatMapIndexed { partIndex, part ->
            part.points.zipWithNext().map { (start, end) ->
                Segment(start, end, Geodesic.distanceMeters(start, end), 0.0, partIndex)
            }
        }
        require(segments.isNotEmpty()) { "A preview route needs at least one segment" }

        var distance = 0.0
        val cumulative = segments.map { item ->
            val segment = item.copy(startDistanceMeters = distance)
            distance += item.lengthMeters
            segment
        }
        val target = distance * fraction
        // Choose the segment containing the cumulative distance, not the last
        // segment whose end exceeds it. At a junction use the next positive
        // segment's outgoing course; never bridge gaps between path parts.
        val segment = cumulative.firstOrNull {
            it.lengthMeters > 0.0 && target < it.startDistanceMeters + it.lengthMeters
        } ?: cumulative.lastOrNull { it.lengthMeters > 0.0 } ?: cumulative.first()
        val segmentFraction = if (segment.lengthMeters == 0.0) {
            0.0
        } else {
            ((target - segment.startDistanceMeters) / segment.lengthMeters).coerceIn(0.0, 1.0)
        }
        val (coordinate, course) = FlightJourneyEngine.interpolateGreatCircle(
            origin = coordinate(segment.start),
            destination = coordinate(segment.end),
            fraction = segmentFraction,
        )
        val height = minOf(
            MAX_ASSUMED_HEIGHT_M,
            minOf(target, distance - target) * 0.05,
        )
        return RoutePosition(
            point = GeoPoint(coordinate.latitude, coordinate.longitude),
            courseDegrees = course,
            assumedHeightMeters = height,
            pathPartIndex = segment.pathPartIndex,
        )
    }

    private fun fractionAt(startMs: Long, endMs: Long, timeMs: Long): Double =
        ((timeMs - startMs).toDouble() / (endMs - startMs)).coerceIn(0.0, 1.0)

    private fun glareState(position: RoutePosition, timeMs: Long): GlareState {
        val point = position.point
        val sun = FlightJourneyEngine.subsolarPoint(timeMs)
        val latitude = point.lat * PI / 180
        val declination = sun.latitude * PI / 180
        val hourAngle = (sun.longitude - point.lon) * PI / 180
        val sineElevation = sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * cos(hourAngle)
        val elevation = asin(sineElevation.coerceIn(-1.0, 1.0)) * 180 / PI
        // The glare contract is 0–25° elevation; the depressed aircraft horizon
        // is used for sunrise/sunset only, not for extending this interval.
        val active = elevation in 0.0..GLARE_MAX_ELEVATION_DEGREES
        if (!active) return GlareState(false, null)

        val bearing = Geodesic.initialBearingDegrees(point, GeoPoint(sun.latitude, sun.longitude))
        return GlareState(true, windowSide(position.courseDegrees, bearing))
    }

    private fun windowSide(courseDegrees: Double, bearingDegrees: Double): PreviewSunWindowSide? {
        val relative = FlightJourneyEngine.signedAngleDelta(courseDegrees, bearingDegrees)
        return when {
            abs(relative) <= WINDOW_ALIGNMENT_TOLERANCE_DEGREES ||
                abs(abs(relative) - 180.0) <= WINDOW_ALIGNMENT_TOLERANCE_DEGREES -> null
            relative < 0.0 -> PreviewSunWindowSide.LEFT
            else -> PreviewSunWindowSide.RIGHT
        }
    }

    private fun coordinate(point: GeoPoint): GeoCoordinate = GeoCoordinate(point.lat, point.lon)
}
