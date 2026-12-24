package io.tripventory.shared.flight.journey

import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.time.Instant

/** Output of [FlightJourneyEngine.estimateFromSchedule]. Never fabricates altitude or speed. */
data class ScheduleEstimateResult(
    val position: GeoCoordinate,
    val headingDegrees: Double,
    val distanceTraveledKm: Double,
    val distanceRemainingKm: Double,
    val totalDistanceKm: Double,
    val progressFraction: Double,
    val phase: FlightJourneyPhase
)

/** Output of [FlightJourneyEngine.computeProgressFromObserved]. */
data class ObservedProgressResult(
    val distanceTraveledKm: Double,
    val distanceRemainingKm: Double,
    val totalDistanceKm: Double,
    val progressFraction: Double,
    val distanceBasis: DistanceBasis
)

/** Frame interpolated along a historical track or great-circle fallback during replay. */
data class ReplayFrame(
    val position: GeoCoordinate,
    val headingDegrees: Double,
    val progressFraction: Double,
    val distanceTraveledKm: Double,
    val distanceRemainingKm: Double,
    val altitudeMeters: Int? = null,
    val groundSpeedKmh: Int? = null,
    val verticalSpeedMps: Double? = null,
    val recordedAtUtc: String? = null,
    val fromRecordedTrack: Boolean,
    val segmentIndex: Int = -1,
    val inGap: Boolean = false
)

/**
 * Pure-KMP deterministic math engine for Live Flight Journey.
 * Reuses [FlightDistanceCalculator] (Haversine `R = 6371.0088 km`) and [FlightRouteGeometry].
 * Handles antimeridian crossings, polar/long-haul arcs, holding-pattern detection,
 * historical trajectory replay, and solar terminator illumination geometry.
 */
object FlightJourneyEngine {
    const val HOLDING_MIN_POINTS = 6
    const val HOLDING_CUMULATIVE_TURN_DEG = 300.0
    const val HOLDING_MAX_RADIUS_KM = 45.0
    const val HOLDING_MIN_HEADING_DELTA_DEG = 5.0

    /** Initial great-circle bearing from [from] to [to] in `[0.0, 360.0)` degrees clockwise from true north. */
    fun bearingDegrees(from: GeoCoordinate, to: GeoCoordinate): Double {
        if (from == to) return 0.0
        val lat1 = from.latitude.toRadians()
        val lat2 = to.latitude.toRadians()
        val dLon = (to.longitude - from.longitude).toRadians()
        val y = sin(dLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
        val deg = atan2(y, x).toDegrees()
        return normalizeBearing(deg)
    }

    /** Normalizes any finite degree angle to `[0.0, 360.0)`. */
    fun normalizeBearing(degrees: Double): Double {
        if (!degrees.isFinite()) return 0.0
        val mod = degrees % 360.0
        return if (mod < 0.0) mod + 360.0 else if (mod == 360.0) 0.0 else mod
    }

    /** Shortest signed angular delta from [fromDeg] to [toDeg] in `(-180.0, 180.0]`. */
    fun signedAngleDelta(fromDeg: Double, toDeg: Double): Double {
        var delta = (toDeg - fromDeg) % 360.0
        if (delta > 180.0) delta -= 360.0
        if (delta <= -180.0) delta += 360.0
        return delta
    }

    /** Interpolates between two headings along the shortest angular arc. */
    fun interpolateBearing(fromDeg: Double, toDeg: Double, fraction: Double): Double {
        val f = fraction.coerceIn(0.0, 1.0)
        return normalizeBearing(fromDeg + signedAngleDelta(fromDeg, toDeg) * f)
    }

    /**
     * Great-circle position and forward true heading at [fraction] in `[0.0, 1.0]`
     * from [origin] to [destination]. Safe across the antimeridian (±180°).
     */
    fun interpolateGreatCircle(
        origin: GeoCoordinate,
        destination: GeoCoordinate,
        fraction: Double
    ): Pair<GeoCoordinate, Double> {
        val f = fraction.coerceIn(0.0, 1.0)
        if (origin == destination) return origin to 0.0
        val a = unitVector(origin)
        val b = unitVector(destination)
        val dot = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0)
        val angle = acos(dot)
        if (angle < 1e-9) return origin to 0.0
        if (f <= 0.0) return origin to bearingDegrees(origin, destination)
        if (f >= 1.0) {
            val prev = interpolatePoint(a, b, angle, 0.999)
            return destination to bearingDegrees(prev, destination)
        }
        val current = interpolatePoint(a, b, angle, f)
        val lookAheadFraction = min(1.0, f + max(0.001, 0.01 / max(angle, 0.01)))
        val heading = if (lookAheadFraction > f) {
            bearingDegrees(current, interpolatePoint(a, b, angle, lookAheadFraction))
        } else {
            bearingDegrees(interpolatePoint(a, b, angle, max(0.0, f - 0.001)), current)
        }
        return current to heading
    }

    /**
     * Estimates aircraft position purely from schedule/actual departure & arrival timestamps.
     * Never fabricates altitude, ground speed, or vertical speed.
     */
    fun estimateFromSchedule(
        origin: GeoCoordinate,
        destination: GeoCoordinate,
        departureEpochMs: Long,
        arrivalEpochMs: Long,
        nowEpochMs: Long
    ): ScheduleEstimateResult {
        val totalKm = FlightDistanceCalculator.greatCircleKm(origin, destination)
        val durationMs = (arrivalEpochMs - departureEpochMs).coerceAtLeast(1L)
        val rawFraction = (nowEpochMs - departureEpochMs).toDouble() / durationMs.toDouble()
        val fraction = rawFraction.coerceIn(0.0, 1.0)
        val (pos, heading) = interpolateGreatCircle(origin, destination, fraction)
        val phase = when {
            nowEpochMs < departureEpochMs -> FlightJourneyPhase.SCHEDULED
            nowEpochMs >= arrivalEpochMs -> FlightJourneyPhase.LANDED
            else -> FlightJourneyPhase.CRUISING
        }
        val traveledKm = totalKm * fraction
        val remainingKm = max(0.0, totalKm - traveledKm)
        return ScheduleEstimateResult(
            position = pos,
            headingDegrees = heading,
            distanceTraveledKm = traveledKm,
            distanceRemainingKm = remainingKm,
            totalDistanceKm = totalKm,
            progressFraction = fraction,
            phase = phase
        )
    }

    /** Sums Haversine distances across consecutive valid points in a trajectory. */
    fun gapIndices(points: List<FlightTrackPointDto>): Set<Int> = buildSet {
        var previous: Long? = null
        points.forEachIndexed { index, point ->
            val time = runCatching { Instant.parse(point.recordedAtUtc).toEpochMilliseconds() }.getOrNull()
            val last = previous
            if (index > 0 && (time == null || last == null || time - last !in 1L..600_000L)) add(index)
            previous = time
        }
    }

    fun polylineDistanceKm(points: List<FlightTrackPointDto>, gaps: Set<Int> = emptySet()): Double {
        var total = 0.0
        for (i in 1 until points.size) {
            if (i in gaps) continue
            val a = GeoCoordinate.fromNullable(points[i - 1].latitude, points[i - 1].longitude) ?: continue
            val b = GeoCoordinate.fromNullable(points[i].latitude, points[i].longitude) ?: continue
            total += FlightDistanceCalculator.greatCircleKm(a, b)
        }
        return total
    }

    /**
     * Computes traveled, remaining, and total distance from an observed aircraft coordinate
     * and optional recorded track points. Uses actual destination when diverted.
     */
    fun computeProgressFromObserved(
        origin: GeoCoordinate,
        destination: GeoCoordinate,
        observed: GeoCoordinate,
        flownTrack: List<FlightTrackPointDto>
    ): ObservedProgressResult {
        val directTotalKm = FlightDistanceCalculator.greatCircleKm(origin, destination)
        val remainingKm = FlightDistanceCalculator.greatCircleKm(observed, destination)

        val validTrack = flownTrack.mapNotNull { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val (traveledKm, basis) = if (validTrack.size >= 2) {
            var sum = FlightDistanceCalculator.greatCircleKm(origin, validTrack.first())
                .takeIf { it < 200.0 } ?: 0.0
            for (i in 1 until validTrack.size) {
                sum += FlightDistanceCalculator.greatCircleKm(validTrack[i - 1], validTrack[i])
            }
            val tailGap = FlightDistanceCalculator.greatCircleKm(validTrack.last(), observed)
            sum += tailGap
            sum to DistanceBasis.RECORDED_TRACK
        } else {
            val fromOrigin = FlightDistanceCalculator.greatCircleKm(origin, observed)
            fromOrigin to DistanceBasis.GREAT_CIRCLE_FROM_OBSERVED
        }

        val effectiveTotal = max(directTotalKm, traveledKm + remainingKm)
        val fraction = if (directTotalKm < 1e-6) {
            1.0
        } else if (traveledKm + remainingKm > 0.0) {
            (traveledKm / (traveledKm + remainingKm)).coerceIn(0.0, 1.0)
        } else {
            0.0
        }
        return ObservedProgressResult(
            distanceTraveledKm = traveledKm,
            distanceRemainingKm = remainingKm,
            totalDistanceKm = effectiveTotal,
            progressFraction = fraction,
            distanceBasis = basis
        )
    }

    /**
     * Detects a holding pattern by inspecting the most recent track window:
     * returns true when cumulative absolute heading change >= 300° while remaining
     * within a compact spatial radius (< 45 km around the window centroid).
     */
    fun detectHoldingPattern(track: List<FlightTrackPointDto>): Boolean {
        val window = track.takeLast(18)
        if (window.size < HOLDING_MIN_POINTS) return false
        val coords = window.mapNotNull { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        if (coords.size < HOLDING_MIN_POINTS) return false

        // Compute headings from recorded heading or consecutive point bearings.
        val headings = ArrayList<Double>(window.size)
        for (i in window.indices) {
            val recorded = window[i].headingDegrees
            if (recorded != null && recorded.isFinite()) {
                headings.add(normalizeBearing(recorded))
            } else if (i > 0) {
                val prev = GeoCoordinate.fromNullable(window[i - 1].latitude, window[i - 1].longitude)
                val curr = GeoCoordinate.fromNullable(window[i].latitude, window[i].longitude)
                if (prev != null && curr != null && FlightDistanceCalculator.greatCircleKm(prev, curr) > 0.5) {
                    headings.add(bearingDegrees(prev, curr))
                }
            }
        }
        if (headings.size < HOLDING_MIN_POINTS - 1) return false

        var cumulativeTurn = 0.0
        for (i in 1 until headings.size) {
            val delta = abs(signedAngleDelta(headings[i - 1], headings[i]))
            if (delta >= HOLDING_MIN_HEADING_DELTA_DEG) {
                cumulativeTurn += delta
            }
        }
        if (cumulativeTurn < HOLDING_CUMULATIVE_TURN_DEG) return false

        // Verify spatial compactness using circular mean for longitude (antimeridian-safe).
        val centroid = circularCentroid(coords)
        val maxDistKm = coords.maxOf { FlightDistanceCalculator.greatCircleKm(centroid, it) }
        return maxDistKm <= HOLDING_MAX_RADIUS_KM
    }

    /**
     * Interpolates a replay frame at normalized [progress] in `[0.0, 1.0]`.
     * Uses recorded [track] (time-weighted when timestamps are valid, else distance-weighted)
     * or falls back cleanly to [fallbackRoute] without fabricating altitude/speed.
     */
    fun replayFrameAt(
        track: List<FlightTrackPointDto>,
        fallbackRoute: List<GeoCoordinate>,
        progress: Double,
        gaps: Set<Int> = emptySet()
    ): ReplayFrame? = prepareReplay(track, fallbackRoute, gaps)(progress)

    /** Build the timestamp and distance index once per track, outside the animation loop. */
    fun prepareReplay(
        track: List<FlightTrackPointDto>,
        fallbackRoute: List<GeoCoordinate>,
        gaps: Set<Int> = emptySet()
    ): (Double) -> ReplayFrame? {
        if (track.size >= 2) {
            val coords = track.mapNotNull { pt ->
                GeoCoordinate.fromNullable(pt.latitude, pt.longitude)?.let { pt to it }
            }
            if (coords.size >= 2) {
                val cumulativeKm = DoubleArray(coords.size)
                for (i in 1 until coords.size) {
                    cumulativeKm[i] = cumulativeKm[i - 1] +
                        if (i in gaps) 0.0 else FlightDistanceCalculator.greatCircleKm(coords[i - 1].second, coords[i].second)
                }
                val totalKm = cumulativeKm.last()
                val targetTimes = coords.mapNotNull { runCatching { Instant.parse(it.first.recordedAtUtc).toEpochMilliseconds() }.getOrNull() }
                val hasValidTimes = targetTimes.size == coords.size && targetTimes.zipWithNext().all { (a, b) -> b > a }

                return { progress ->
                    val f = progress.coerceIn(0.0, 1.0)
                    val idxAndLocal: Pair<Int, Double> = if (hasValidTimes) {
                        val startMs = targetTimes.first()
                        val endMs = targetTimes.last()
                        val targetMs = startMs + ((endMs - startMs) * f).toLong()
                        val found = targetTimes.binarySearch(targetMs)
                        val segIdx = ((if (found >= 0) found else -found - 1) - 1).coerceIn(0, targetTimes.size - 2)
                        val span = (targetTimes[segIdx + 1] - targetTimes[segIdx]).coerceAtLeast(1L)
                        segIdx to ((targetMs - targetTimes[segIdx]).toDouble() / span).coerceIn(0.0, 1.0)
                    } else {
                        val targetKm = totalKm * f
                        val found = cumulativeKm.asList().binarySearch(targetKm)
                        val segIdx = ((if (found >= 0) found else -found - 1) - 1).coerceIn(0, cumulativeKm.size - 2)
                        val span = (cumulativeKm[segIdx + 1] - cumulativeKm[segIdx]).coerceAtLeast(1e-6)
                        segIdx to ((targetKm - cumulativeKm[segIdx]) / span).coerceIn(0.0, 1.0)
                    }

                    val (segIdx, localF) = idxAndLocal
                    val (aDto, aCoord) = coords[segIdx]
                    val (bDto, bCoord) = coords[segIdx + 1]
                    val missing = segIdx + 1 in gaps
                    val inGap = missing && localF > 0 && localF < 1
                    val at = if (missing && localF < 1) 0.0 else localF
                    val (pos, gcHeading) = interpolateGreatCircle(aCoord, bCoord, at)
                    val heading = if (aDto.headingDegrees != null && bDto.headingDegrees != null) {
                        interpolateBearing(aDto.headingDegrees, bDto.headingDegrees, localF)
                    } else {
                        aDto.headingDegrees ?: bDto.headingDegrees ?: gcHeading
                    }
                    val traveledKm = cumulativeKm[segIdx] + if (missing) 0.0 else FlightDistanceCalculator.greatCircleKm(aCoord, pos)
                    val remainingKm = max(0.0, totalKm - traveledKm)
                    ReplayFrame(
                        position = pos,
                        headingDegrees = normalizeBearing(heading),
                        progressFraction = f,
                        distanceTraveledKm = traveledKm,
                        distanceRemainingKm = remainingKm,
                        altitudeMeters = if (inGap) null else lerpInt(aDto.altitudeMeters, bDto.altitudeMeters, localF),
                        groundSpeedKmh = if (inGap) null else lerpInt(aDto.groundSpeedKmh, bDto.groundSpeedKmh, localF),
                        verticalSpeedMps = if (inGap) null else lerpDouble(aDto.verticalSpeedMps, bDto.verticalSpeedMps, localF),
                        recordedAtUtc = if (hasValidTimes) {
                            Instant.fromEpochMilliseconds(targetTimes.first() + ((targetTimes.last() - targetTimes.first()) * f).toLong()).toString()
                        } else aDto.recordedAtUtc,
                        fromRecordedTrack = true,
                        inGap = inGap,
                        segmentIndex = segIdx
                    )
                }
            }
        }

        return { progress -> fallbackFrame(fallbackRoute, progress.coerceIn(0.0, 1.0)) }
    }

    private fun fallbackFrame(fallbackRoute: List<GeoCoordinate>, f: Double): ReplayFrame? {
        if (fallbackRoute.size >= 2) {
            val origin = fallbackRoute.first()
            val destination = fallbackRoute.last()
            val totalKm = FlightDistanceCalculator.greatCircleKm(origin, destination)
            val (pos, heading) = interpolateGreatCircle(origin, destination, f)
            return ReplayFrame(
                position = pos,
                headingDegrees = heading,
                progressFraction = f,
                distanceTraveledKm = totalKm * f,
                distanceRemainingKm = max(0.0, totalKm * (1.0 - f)),
                fromRecordedTrack = false
            )
        }
        return null
    }

    /** Computes the subsolar geographic point `(lat, lon)` for a UTC epoch millisecond timestamp. */
    fun subsolarPoint(utcEpochMs: Long): GeoCoordinate {
        val julianDay = utcEpochMs / 86_400_000.0 + 2440587.5
        val n = julianDay - 2451545.0
        val meanLongitude = normalizeBearing(280.460 + 0.9856474 * n)
        val meanAnomaly = normalizeBearing(357.528 + 0.9856003 * n).toRadians()
        val eclipticLon = normalizeBearing(
            meanLongitude + 1.915 * sin(meanAnomaly) + 0.020 * sin(2.0 * meanAnomaly)
        ).toRadians()
        val obliquity = (23.439 - 0.0000004 * n).toRadians()
        val declination = asin(sin(obliquity) * sin(eclipticLon)).toDegrees().coerceIn(-23.5, 23.5)

        // Equation of time approximation via right ascension vs mean longitude.
        val gmstHours = (18.697374558 + 24.06570982441908 * n) % 24.0
        val gmstDeg = normalizeBearing(gmstHours * 15.0)
        val raDeg = normalizeBearing(atan2(cos(obliquity) * sin(eclipticLon), cos(eclipticLon)).toDegrees())
        val rawLon = raDeg - gmstDeg
        val subsolarLon = ((rawLon + 540.0) % 360.0) - 180.0
        return GeoCoordinate(declination, subsolarLon)
    }

    /**
     * Generates the solar terminator polyline from longitude `-180°` to `+180°`.
     * Points are strictly ordered eastward with latitude in `[-85, 85]` for Web-Mercator safety.
     */
    fun solarTerminatorCurve(utcEpochMs: Long, stepDegrees: Int = 4): List<GeoCoordinate> {
        require(stepDegrees in 1..30) { "stepDegrees must be in 1..30" }
        val sun = subsolarPoint(utcEpochMs)
        val decRad = sun.latitude.toRadians()
        val points = mutableListOf<GeoCoordinate>()
        var lon = -180
        while (lon <= 180) {
            val hourAngle = (lon - sun.longitude).toRadians()
            val lat = if (abs(tanApprox(decRad)) < 1e-4) {
                if (cos(hourAngle) >= 0.0) 85.0 else -85.0
            } else {
                atan(-cos(hourAngle) / tanApprox(decRad)).toDegrees().coerceIn(-85.0, 85.0)
            }
            points.add(GeoCoordinate(lat, lon.toDouble()))
            lon += stepDegrees
        }
        if (points.last().longitude < 180.0) {
            val hourAngle = (180.0 - sun.longitude).toRadians()
            val lat = if (abs(tanApprox(decRad)) < 1e-4) {
                if (cos(hourAngle) >= 0.0) 85.0 else -85.0
            } else {
                atan(-cos(hourAngle) / tanApprox(decRad)).toDegrees().coerceIn(-85.0, 85.0)
            }
            points.add(GeoCoordinate(lat, 180.0))
        }
        return points
    }

    /** Convenience wrapper for great-circle segments split at the antimeridian. */
    fun greatCircleSegments(origin: GeoCoordinate, destination: GeoCoordinate, maxStepDegrees: Double = 2.0): List<List<GeoCoordinate>> =
        FlightRouteGeometry.segments(origin, destination, maxStepDegrees)

    private fun interpolatePoint(a: DoubleArray, b: DoubleArray, angle: Double, f: Double): GeoCoordinate {
        val sinAngle = sin(angle)
        val wa = sin((1.0 - f) * angle) / sinAngle
        val wb = sin(f * angle) / sinAngle
        val x = wa * a[0] + wb * b[0]
        val y = wa * a[1] + wb * b[1]
        val z = wa * a[2] + wb * b[2]
        return GeoCoordinate(
            atan2(z, sqrt(x * x + y * y)).toDegrees().coerceIn(-90.0, 90.0),
            atan2(y, x).toDegrees().coerceIn(-180.0, 180.0)
        )
    }

    private fun circularCentroid(coords: List<GeoCoordinate>): GeoCoordinate {
        var x = 0.0; var y = 0.0; var z = 0.0
        for (c in coords) {
            val u = unitVector(c)
            x += u[0]; y += u[1]; z += u[2]
        }
        val len = sqrt(x * x + y * y + z * z)
        if (len < 1e-9) return coords.first()
        return GeoCoordinate(
            atan2(z / len, sqrt((x * x + y * y) / (len * len))).toDegrees().coerceIn(-90.0, 90.0),
            atan2(y / len, x / len).toDegrees().coerceIn(-180.0, 180.0)
        )
    }

    private fun unitVector(c: GeoCoordinate): DoubleArray {
        val lat = c.latitude.toRadians()
        val lon = c.longitude.toRadians()
        return doubleArrayOf(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }

    private fun lerpInt(a: Int?, b: Int?, f: Double): Int? = when {
        a != null && b != null -> (a + (b - a) * f).toInt()
        else -> if (f < 0.5) a else b
    }

    private fun lerpDouble(a: Double?, b: Double?, f: Double): Double? = when {
        a != null && b != null -> a + (b - a) * f
        else -> if (f < 0.5) a else b
    }

    private fun tanApprox(radians: Double): Double = sin(radians) / cos(radians)
    private fun Double.toRadians(): Double = this * PI / 180.0
    private fun Double.toDegrees(): Double = this * 180.0 / PI
}
