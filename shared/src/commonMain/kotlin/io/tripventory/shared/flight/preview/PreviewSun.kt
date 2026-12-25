package io.tripventory.shared.flight.preview

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.isSunUp
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import kotlinx.datetime.Instant
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToLong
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
        val position = RouteGeometry(input.geometry).positionAt(fraction)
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
        val geometry = RouteGeometry(input.geometry)
        val samplesByPart = geometry.samplesByPart(startMs, endMs)
        val events = samplesByPart.flatMap { samples ->
            val daylightSamples = samples.map { sample ->
                val position = geometry.positionAt(sample)
                sample to isSunUp(position.point, sample.timeMs, position.assumedHeightMeters)
            }
            daylightChanges(geometry, daylightSamples)
        }.map { (sample, rising) ->
            val position = geometry.positionAt(sample)
            val sun = FlightJourneyEngine.subsolarPoint(sample.timeMs)
            val bearing = Geodesic.initialBearingDegrees(position.point, GeoPoint(sun.latitude, sun.longitude))
            PreviewSunEvent(
                approximateUtc = Instant.fromEpochMilliseconds(sample.timeMs),
                rising = rising,
                bearingDegrees = bearing,
                windowSide = windowSide(position.courseDegrees, bearing),
            )
        }.distinctBy { it.approximateUtc to it.rising }

        return PreviewSunRoute(
            assumedHeightMeters = geometry.positionAt(0.5).assumedHeightMeters,
            sunriseSunsetEvents = events,
            glareIntervals = samplesByPart.flatMap { samples ->
                glareIntervals(geometry, samples.map { sample -> sample to glareState(geometry.positionAt(sample), sample.timeMs) })
            },
        )
    }

    private fun daylightChanges(
        geometry: RouteGeometry,
        samples: List<Pair<RouteSample, Boolean?>>,
    ): List<Pair<RouteSample, Boolean>> {
        val changes = mutableListOf<Pair<RouteSample, Boolean>>()
        for (index in 1 until samples.size) {
            val (lowTime, before) = samples[index - 1]
            val (highTime, after) = samples[index]
            if (before == null || after == null || before == after) continue
            if (lowTime.timeMs == highTime.timeMs) continue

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
            changes += high to after
        }
        return changes
    }

    private fun sunUpAt(geometry: RouteGeometry, sample: RouteSample): Boolean? {
        val position = geometry.positionAt(sample)
        return isSunUp(position.point, sample.timeMs, position.assumedHeightMeters)
    }

    private fun glareIntervals(
        geometry: RouteGeometry,
        samples: List<Pair<RouteSample, GlareState>>,
    ): List<PreviewGlareInterval> {
        val intervals = mutableListOf<PreviewGlareInterval>()
        var start: Long? = if (samples.first().second.active) samples.first().first.timeMs else null
        var side = samples.first().second.windowSide

        for (index in 1 until samples.size) {
            val (lowTime, before) = samples[index - 1]
            val (highTime, after) = samples[index]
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

    private fun glareStateAt(geometry: RouteGeometry, sample: RouteSample): GlareState {
        val position = geometry.positionAt(sample)
        return glareState(position, sample.timeMs)
    }

    private fun sampleAt(low: RouteSample, high: RouteSample, midTime: Long): RouteSample {
        val fractionRange = high.distanceFraction - low.distanceFraction
        val timeRange = (high.timeMs - low.timeMs).toDouble()
        val fraction = if (timeRange == 0.0) {
            low.distanceFraction
        } else {
            low.distanceFraction + fractionRange * ((midTime - low.timeMs) / timeRange)
        }
        return RouteSample(midTime, fraction, low.pathPartIndex)
    }

    private data class RoutePosition(
        val point: GeoPoint,
        val courseDegrees: Double,
        val assumedHeightMeters: Double,
    )

    private data class GlareState(
        val active: Boolean,
        val windowSide: PreviewSunWindowSide?,
    )

    private data class RouteSample(
        val timeMs: Long,
        val distanceFraction: Double,
        val pathPartIndex: Int,
    )

    /** Build the normalized preview path and cumulative lengths once per solar route.
     * Each contiguous part uses the same seek engine as rendering and closest-pass timing.
     */
    private class RouteGeometry(geometry: List<PreviewPathPart>) {
        private data class Part(val path: PreviewPath, val startDistanceMeters: Double, val index: Int)

        private val parts: List<Part>
        private val distanceMeters: Double

        init {
            require(geometry.isNotEmpty()) { "A preview route needs at least one segment" }
            var distance = 0.0
            parts = geometry.mapIndexed { index, part ->
                val path = PreviewPath(part)
                Part(path, distance, index).also { distance += path.totalDistanceMeters }
            }
            distanceMeters = distance
        }

        /**
         * Include both sides of each part boundary as separate samples. A solar
         * change in the final/initial minutes of a known part is then visible,
         * without treating the discontinuity itself as a sunrise or sunset.
         */
        fun samplesByPart(startMs: Long, endMs: Long): List<List<RouteSample>> {
            val positive = parts.filter { it.path.totalDistanceMeters > 0.0 }
            val sampledParts = positive.ifEmpty { listOf(parts.first()) }
            return sampledParts.mapNotNull { part ->
                val lowFraction = if (distanceMeters == 0.0) 0.0 else part.startDistanceMeters / distanceMeters
                val highFraction = if (distanceMeters == 0.0) 1.0 else
                    (part.startDistanceMeters + part.path.totalDistanceMeters) / distanceMeters
                val lowTime = startMs + ((endMs - startMs) * lowFraction).roundToLong()
                val highTime = startMs + ((endMs - startMs) * highFraction).roundToLong()
                if (highTime <= lowTime) return@mapNotNull null
                buildList {
                    add(RouteSample(lowTime, lowFraction, part.index))
                    var time = startMs + ((lowTime - startMs) / SAMPLE_INTERVAL_MS + 1) * SAMPLE_INTERVAL_MS
                    while (time < highTime) {
                        add(RouteSample(time, fractionAt(startMs, endMs, time), part.index))
                        time += SAMPLE_INTERVAL_MS
                    }
                    add(RouteSample(highTime, highFraction, part.index))
                }
            }
        }

        fun positionAt(fraction: Double): RoutePosition {
            val target = distanceMeters * fraction
            // A junction belongs to the next positive part; a final endpoint
            // belongs to the last positive part. Never interpolate across a gap.
            val part = parts.firstOrNull {
                it.path.totalDistanceMeters > 0.0 && target < it.startDistanceMeters + it.path.totalDistanceMeters
            } ?: parts.lastOrNull { it.path.totalDistanceMeters > 0.0 } ?: parts.first()
            return positionAt(target, part)
        }

        fun positionAt(sample: RouteSample): RoutePosition =
            positionAt(distanceMeters * sample.distanceFraction, parts[sample.pathPartIndex])

        private fun positionAt(target: Double, part: Part): RoutePosition {
            val position = requireNotNull(part.path.seek(target - part.startDistanceMeters))
            val height = minOf(
                MAX_ASSUMED_HEIGHT_M,
                minOf(target, distanceMeters - target) * 0.05,
            )
            return RoutePosition(position.point, position.courseDegrees, height)
        }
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
}
