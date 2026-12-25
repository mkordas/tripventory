package io.tripventory.shared.flight.journey

import io.tripventory.shared.api.FlightTrackPointDto
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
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
 * Reuses [FlightDistanceCalculator] (Haversine `R = 6371.0088 km`), [Geodesic], and [FlightRouteGeometry].
 * Handles antimeridian crossings, polar/long-haul arcs, holding-pattern detection,
 * historical trajectory replay, and solar terminator illumination geometry.
 */
object FlightJourneyEngine {
    private const val ANTIPODAL_THRESHOLD_RADIANS = 1e-6
    const val HOLDING_MIN_POINTS = 6
    const val HOLDING_CUMULATIVE_TURN_DEG = 300.0
    const val HOLDING_MAX_RADIUS_KM = 45.0
    const val HOLDING_MIN_HEADING_DELTA_DEG = 5.0

    /** Initial great-circle bearing from [from] to [to] in `[0.0, 360.0)` degrees clockwise from true north. */
    fun bearingDegrees(from: GeoCoordinate, to: GeoCoordinate): Double {
        if (from == to) return 0.0
        return Geodesic.initialBearingDegrees(
            GeoPoint(from.latitude, from.longitude),
            GeoPoint(to.latitude, to.longitude)
        )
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
     * Resolve only ambiguous preview legs using the same deterministic midpoint as the
     * existing antipodal interpolator. The two minor arcs meet at that midpoint and
     * terminate at the actual endpoint, even for near-antipodes. Ordinary legs and
     * contiguous part boundaries are unchanged.
     */
    internal fun resolveAmbiguousPreviewPath(points: List<GeoPoint>): List<GeoPoint> {
        if (points.size < 2 || points.any { !it.isValid }) return points
        var expanded: MutableList<GeoPoint>? = null
        for (i in 0 until points.lastIndex) {
            val from = points[i]
            val to = points[i + 1]
            val a = unitVector(GeoCoordinate(from.lat, from.lon))
            val b = unitVector(GeoCoordinate(to.lat, to.lon))
            val angle = acos((a[0] * b[0] + a[1] * b[1] + a[2] * b[2]).coerceIn(-1.0, 1.0))
            if (PI - angle < ANTIPODAL_THRESHOLD_RADIANS) {
                val midpoint = interpolatePoint(a, b, angle, 0.5)
                val target = expanded ?: points.subList(0, i + 1).toMutableList().also { expanded = it }
                target.add(GeoPoint(midpoint.latitude, midpoint.longitude))
            }
            expanded?.add(to)
        }
        return expanded ?: points
    }

    /**
     * Great-circle position and forward true heading at [fraction] in `[0.0, 1.0]`
     * from [origin] to [destination]. Safe across the antimeridian (±180°) and antipodes.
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
        if (f <= 0.0) {
            return if (PI - angle < ANTIPODAL_THRESHOLD_RADIANS) {
                val next = interpolatePoint(a, b, angle, 0.001)
                origin to bearingDegrees(origin, next)
            } else origin to bearingDegrees(origin, destination)
        }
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

    /** Returns indices of track points that follow a missing/invalid/large (>10 min) timestamp gap. */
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
     * Recorded-track basis includes estimated endpoint legs, excludes known gaps, and
     * totals only the accounted distance plus estimated remaining distance.
     */
    fun computeProgressFromObserved(
        origin: GeoCoordinate,
        destination: GeoCoordinate,
        observed: GeoCoordinate,
        flownTrack: List<FlightTrackPointDto>,
        gaps: Set<Int> = emptySet()
    ): ObservedProgressResult {
        val remainingKm = FlightDistanceCalculator.greatCircleKm(observed, destination)

        val validEntries = flownTrack.mapIndexedNotNull { rawIdx, pt ->
            GeoCoordinate.fromNullable(pt.latitude, pt.longitude)?.let { Triple(rawIdx, pt, it) }
        }
        val (traveledKm, basis) = if (validEntries.size >= 2) {
            // Always credit the unrecorded great-circle leg from origin to first track point so
            // distanceTraveledKm never plummets when tracking starts >= 200 km offshore/en route.
            var sum = FlightDistanceCalculator.greatCircleKm(origin, validEntries.first().third)
            for (i in 1 until validEntries.size) {
                val rawIdx = validEntries[i].first
                if ((validEntries[i - 1].first + 1..rawIdx).any { it in gaps }) continue
                sum += FlightDistanceCalculator.greatCircleKm(validEntries[i - 1].third, validEntries[i].third)
            }
            val tailGap = FlightDistanceCalculator.greatCircleKm(validEntries.last().third, observed)
            sum += tailGap
            sum to DistanceBasis.RECORDED_TRACK
        } else {
            val fromOrigin = FlightDistanceCalculator.greatCircleKm(origin, observed)
            fromOrigin to DistanceBasis.GREAT_CIRCLE_FROM_OBSERVED
        }

        val effectiveTotal = traveledKm + remainingKm
        val fraction = if (effectiveTotal > 1e-6) {
            (traveledKm / effectiveTotal).coerceIn(0.0, 1.0)
        } else {
            1.0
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
            val rawIndexed = track.mapIndexedNotNull { rawIdx, pt ->
                GeoCoordinate.fromNullable(pt.latitude, pt.longitude)?.let { Triple(rawIdx, pt, it) }
            }
            if (rawIndexed.size >= 2) {
                // Remap caller-supplied gap indices from raw track positions onto filtered valid coordinates.
                val alignedGaps = buildSet {
                    for (i in 1 until rawIndexed.size) {
                        val prevRaw = rawIndexed[i - 1].first
                        val currRaw = rawIndexed[i].first
                        if (((prevRaw + 1)..currRaw).any { it in gaps }) add(i)
                    }
                }
                val coords = rawIndexed.map { it.second to it.third }
                val cumulativeKm = DoubleArray(coords.size)
                for (i in 1 until coords.size) {
                    cumulativeKm[i] = cumulativeKm[i - 1] +
                        if (i in alignedGaps) 0.0 else FlightDistanceCalculator.greatCircleKm(coords[i - 1].second, coords[i].second)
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
                    val missing = segIdx + 1 in alignedGaps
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
                        } else null, // Distance-weighted replay has no trustworthy instant.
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
        val tanDec = tanApprox(decRad)
        fun latitudeAt(lonDeg: Double): Double {
            val hourAngle = (lonDeg - sun.longitude).toRadians()
            return if (abs(tanDec) < 1e-4) {
                // Match atan(-cos(hourAngle) / tanDec) polarity so nightIsNorth = (sun.latitude < 0) stays consistent.
                val dayPole = if (decRad >= 0.0) -85.0 else 85.0
                if (cos(hourAngle) >= 0.0) dayPole else -dayPole
            } else {
                atan(-cos(hourAngle) / tanDec).toDegrees().coerceIn(-85.0, 85.0)
            }
        }
        val points = mutableListOf<GeoCoordinate>()
        var lon = -180
        while (lon <= 180) {
            points.add(GeoCoordinate(latitudeAt(lon.toDouble()), lon.toDouble()))
            lon += stepDegrees
        }
        if (points.last().longitude < 180.0) {
            points.add(GeoCoordinate(latitudeAt(180.0), 180.0))
        }
        return points
    }

    /** Convenience wrapper for great-circle segments split at the antimeridian. */
    fun greatCircleSegments(origin: GeoCoordinate, destination: GeoCoordinate, maxStepDegrees: Double = 2.0): List<List<GeoCoordinate>> =
        FlightRouteGeometry.segments(origin, destination, maxStepDegrees)

    private fun interpolatePoint(a: DoubleArray, b: DoubleArray, angle: Double, f: Double): GeoCoordinate {
        val x: Double
        val y: Double
        val z: Double
        if (PI - angle < ANTIPODAL_THRESHOLD_RADIANS) {
            // Antipodal points: pick a deterministic unit vector orthogonal to [a] and slerp through it.
            val ax = a[0]; val ay = a[1]; val az = a[2]
            val rx = if (abs(ax) < 0.9) 1.0 else 0.0
            val ry = if (abs(ax) < 0.9) 0.0 else 1.0
            val rz = 0.0
            var ox = ay * rz - az * ry
            var oy = az * rx - ax * rz
            var oz = ax * ry - ay * rx
            val olen = sqrt(ox * ox + oy * oy + oz * oz).coerceAtLeast(1e-12)
            ox /= olen; oy /= olen; oz /= olen
            val theta = f * PI
            val c = cos(theta); val s = sin(theta)
            x = ax * c + ox * s
            y = ay * c + oy * s
            z = az * c + oz * s
        } else {
            val sinAngle = sin(angle)
            val wa = sin((1.0 - f) * angle) / sinAngle
            val wb = sin(f * angle) / sinAngle
            x = wa * a[0] + wb * b[0]
            y = wa * a[1] + wb * b[1]
            z = wa * a[2] + wb * b[2]
        }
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
