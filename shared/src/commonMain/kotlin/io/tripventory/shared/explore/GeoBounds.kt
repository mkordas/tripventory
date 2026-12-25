package io.tripventory.shared.explore

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** A WGS-84 geographic coordinate in decimal degrees. */
data class GeoPoint(val lat: Double, val lon: Double) {
    /** True when both coordinates are finite and within valid WGS-84 bounds. */
    val isValid: Boolean
        get() = lat.isFinite() && lon.isFinite() && lat in -90.0..90.0 && lon in -180.0..180.0

    /** Returns a copy with longitude normalized to `[-180.0, 180.0]`. */
    fun normalized(): GeoPoint = GeoPoint(lat, Geodesic.normalizeLon(lon))
}

/**
 * Geographic bounding box in WGS-84 decimal degrees.
 *
 * Bounds may cross the antimeridian (`west > east`), in which case longitudes
 * `>= west` OR `<= east` are inside.
 */
data class GeoBounds(
    val south: Double,
    val west: Double,
    val north: Double,
    val east: Double,
) {
    val crossesAntimeridian: Boolean
        get() = west > east

    /** True when `(lat, lon)` is finite and falls within this bounding box (inclusive). */
    fun contains(lat: Double, lon: Double): Boolean {
        if (!lat.isFinite() || !lon.isFinite()) return false
        if (lat < south || lat > north) return false
        if (west <= -180.0 && east >= 180.0) return true
        val nLon = Geodesic.normalizeLon(lon)
        fun includes(value: Double): Boolean = if (west <= east) {
            value >= west && value <= east
        } else {
            value >= west || value <= east
        }
        return includes(nLon) || (abs(nLon) == 180.0 && includes(-nLon))
    }

    fun contains(point: GeoPoint): Boolean = point.isValid && contains(point.lat, point.lon)

    /** True when this box intersects [other], accounting for antimeridian crossings on either side. */
    fun intersects(other: GeoBounds): Boolean {
        if (south > other.north || north < other.south) return false
        if (contains(max(south, other.south), 180.0) && other.contains(max(south, other.south), 180.0)) return true
        val aSpans = lonSpans()
        val bSpans = other.lonSpans()
        for (a in aSpans) {
            for (b in bSpans) {
                if (a.first <= b.second && a.second >= b.first) return true
            }
        }
        return false
    }

    private fun lonSpans(): List<Pair<Double, Double>> =
        if (west <= east) listOf(west to east)
        else listOf(west to 180.0, -180.0 to east)

    companion object {
        val WORLD = GeoBounds(-90.0, -180.0, 90.0, 180.0)

        /**
         * Computes the minimal-width bounding box covering [points], crossing the
         * antimeridian (`west > east`) when that yields a smaller longitude span.
         */
        fun fromPoints(points: List<GeoPoint>): GeoBounds {
            require(points.isNotEmpty() && points.all { it.isValid }) { "GeoBounds requires valid points" }
            var minLat = Double.POSITIVE_INFINITY
            var maxLat = Double.NEGATIVE_INFINITY
            val lons = DoubleArray(points.size)
            for (i in points.indices) {
                val p = points[i]
                if (p.lat < minLat) minLat = p.lat
                if (p.lat > maxLat) maxLat = p.lat
                lons[i] = Geodesic.normalizeLonHalfOpen(p.lon)
            }
            if (points.size == 1) {
                val lon = Geodesic.normalizeLonHalfOpen(points[0].lon)
                return GeoBounds(minLat, lon, maxLat, lon)
            }
            lons.sort()
            var maxGap = (lons[0] + 360.0) - lons[lons.lastIndex]
            var bestWest = lons[0]
            var bestEast = lons[lons.lastIndex]
            for (i in 0 until lons.lastIndex) {
                val gap = lons[i + 1] - lons[i]
                if (gap > maxGap) {
                    maxGap = gap
                    bestWest = lons[i + 1]
                    bestEast = lons[i]
                }
            }
            return GeoBounds(minLat, bestWest, maxLat, bestEast)
        }
    }
}

/** Pure spherical geodesic and Web-Mercator utilities. */
object Geodesic {
    /** Mean IUGG Earth radius in meters. */
    const val EARTH_RADIUS_M: Double = 6_371_008.8

    /** Standard Web-Mercator latitude clamp. */
    const val MAX_MERCATOR_LAT: Double = 85.05112878

    private const val DEG_TO_RAD: Double = PI / 180.0
    private const val RAD_TO_DEG: Double = 180.0 / PI

    /** Normalizes longitude to `[-180.0, 180.0]`, preserving `+180.0` and `-180.0`. */
    fun normalizeLon(lon: Double): Double {
        if (!lon.isFinite()) return lon
        if (lon in -180.0..180.0) return lon
        val wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (wrapped == -180.0 && lon > 0.0) 180.0 else wrapped
    }

    /** Normalizes longitude to `[-180.0, 180.0)` so `180.0` maps to `-180.0`. */
    fun normalizeLonHalfOpen(lon: Double): Double {
        val wrapped = ((lon + 180.0) % 360.0 + 360.0) % 360.0 - 180.0
        return if (wrapped >= 180.0) -180.0 else wrapped
    }

    /** Distance to the geometric horizon from [heightMeters] above a spherical Earth. */
    fun horizonMeters(heightMeters: Double): Double {
        require(heightMeters.isFinite() && heightMeters >= 0.0) {
            "Height must be finite and non-negative"
        }
        return sqrt(heightMeters * (2.0 * EARTH_RADIUS_M + heightMeters))
    }

    /** Preview paths treat numerically equivalent fixes as zero-length legs, including pole/dateline aliases. */
    internal fun previewSegmentDistanceMeters(a: GeoPoint, b: GeoPoint): Double =
        distanceMeters(a, b).let { if (it <= 1e-6) 0.0 else it }

    /** Great-circle haversine distance in meters between [a] and [b]. */
    fun distanceMeters(a: GeoPoint, b: GeoPoint): Double =
        distanceMeters(a.lat, a.lon, b.lat, b.lon)

    /** Great-circle haversine distance in meters between two lat/lon pairs. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val phi1 = lat1 * DEG_TO_RAD
        val phi2 = lat2 * DEG_TO_RAD
        val dPhi = (lat2 - lat1) * DEG_TO_RAD
        val dLambda = (lon2 - lon1) * DEG_TO_RAD
        val sinHalfPhi = sin(dPhi * 0.5)
        val sinHalfLambda = sin(dLambda * 0.5)
        val h = sinHalfPhi * sinHalfPhi + cos(phi1) * cos(phi2) * sinHalfLambda * sinHalfLambda
        val clamped = min(1.0, max(0.0, h))
        return 2.0 * EARTH_RADIUS_M * asin(sqrt(clamped))
    }

    /**
     * Initial forward azimuth (bearing) in degrees `[0.0, 360.0)` from [from] to [to].
     * Returns `0.0` when [from] and [to] coincide.
     */
    fun initialBearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        if (from.lat == to.lat && normalizeLonHalfOpen(from.lon) == normalizeLonHalfOpen(to.lon)) {
            return 0.0
        }
        val phi1 = from.lat * DEG_TO_RAD
        val phi2 = to.lat * DEG_TO_RAD
        val dLambda = (to.lon - from.lon) * DEG_TO_RAD
        val y = sin(dLambda) * cos(phi2)
        val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLambda)
        if (x == 0.0 && y == 0.0) return 0.0
        val deg = atan2(y, x) * RAD_TO_DEG
        val normalized = (deg % 360.0 + 360.0) % 360.0
        return if (normalized >= 360.0) 0.0 else normalized
    }

    /**
     * Closest point on the great-circle minor arc `[start, end]` to [point], together
     * with the great-circle distance in meters. Uses 3D unit-vector geometry so it is
     * exact and numerically stable at the poles and across the antimeridian.
     */
    fun closestPointOnSegment(point: GeoPoint, start: GeoPoint, end: GeoPoint): Pair<GeoPoint, Double> {
        val px = toUnitX(point.lat, point.lon)
        val py = toUnitY(point.lat, point.lon)
        val pz = toUnitZ(point.lat)

        val ax = toUnitX(start.lat, start.lon)
        val ay = toUnitY(start.lat, start.lon)
        val az = toUnitZ(start.lat)

        val bx = toUnitX(end.lat, end.lon)
        val by = toUnitY(end.lat, end.lon)
        val bz = toUnitZ(end.lat)

        // Normal to the great circle plane: N = A x B
        val nx = ay * bz - az * by
        val ny = az * bx - ax * bz
        val nz = ax * by - ay * bx
        val nLen = sqrt(nx * nx + ny * ny + nz * nz)
        if (nLen < 1e-12) {
            val dStart = distanceMeters(point, start)
            val dEnd = distanceMeters(point, end)
            return if (dStart <= dEnd) start to dStart else end to dEnd
        }
        val unx = nx / nLen
        val uny = ny / nLen
        val unz = nz / nLen

        // Project P onto the plane of the great circle: Q = P - (P . n) * n
        val pDotN = px * unx + py * uny + pz * unz
        val qx = px - pDotN * unx
        val qy = py - pDotN * uny
        val qz = pz - pDotN * unz
        val qLen = sqrt(qx * qx + qy * qy + qz * qz)
        if (qLen < 1e-12) {
            // P is at a pole of the great circle: 90 degrees from every point on the arc
            return start to (PI * 0.5 * EARTH_RADIUS_M)
        }
        val uqx = qx / qLen
        val uqy = qy / qLen
        val uqz = qz / qLen

        // Q lies on minor arc AB iff (A x Q) . n >= 0 and (Q x B) . n >= 0
        val aqDotN = (ay * uqz - az * uqy) * unx + (az * uqx - ax * uqz) * uny + (ax * uqy - ay * uqx) * unz
        val qbDotN = (uqy * bz - uqz * by) * unx + (uqz * bx - uqx * bz) * uny + (uqx * by - uqy * bx) * unz

        return if (aqDotN >= -1e-12 && qbDotN >= -1e-12) {
            val closest = GeoPoint(
                lat = asin(uqz.coerceIn(-1.0, 1.0)) * RAD_TO_DEG,
                lon = atan2(uqy, uqx) * RAD_TO_DEG,
            )
            closest to distanceMeters(point, closest)
        } else {
            val dStart = distanceMeters(point, start)
            val dEnd = distanceMeters(point, end)
            if (dStart <= dEnd) start to dStart else end to dEnd
        }
    }

    /** Normalized Web-Mercator X in `[0.0, 1.0)`. */
    fun mercatorX(lon: Double): Double {
        val nLon = normalizeLonHalfOpen(lon)
        return ((nLon + 180.0) / 360.0).coerceIn(0.0, 1.0 - 1e-12)
    }

    /** Normalized Web-Mercator Y in `[0.0, 1.0)`. */
    fun mercatorY(lat: Double): Double {
        val clamped = lat.coerceIn(-MAX_MERCATOR_LAT, MAX_MERCATOR_LAT)
        val rad = clamped * DEG_TO_RAD
        val y = (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / PI) * 0.5
        return y.coerceIn(0.0, 1.0 - 1e-12)
    }

    /** Antimeridian-safe circular centroid for a non-empty list of valid points. */
    fun centroid(points: List<GeoPoint>): GeoPoint {
        require(points.isNotEmpty()) { "Cannot compute centroid of empty points" }
        if (points.size == 1) return points[0].normalized()
        var latSum = 0.0
        var sinLonSum = 0.0
        var cosLonSum = 0.0
        for (p in points) {
            latSum += p.lat
            val lonRad = p.lon * DEG_TO_RAD
            sinLonSum += sin(lonRad)
            cosLonSum += cos(lonRad)
        }
        val avgLat = latSum / points.size
        val avgLon = if (abs(sinLonSum) < 1e-12 && abs(cosLonSum) < 1e-12) {
            normalizeLon(points[0].lon)
        } else {
            atan2(sinLonSum, cosLonSum) * RAD_TO_DEG
        }
        return GeoPoint(avgLat, normalizeLon(avgLon))
    }

    private fun toUnitX(lat: Double, lon: Double): Double = cos(lat * DEG_TO_RAD) * cos(lon * DEG_TO_RAD)
    private fun toUnitY(lat: Double, lon: Double): Double = cos(lat * DEG_TO_RAD) * sin(lon * DEG_TO_RAD)
    private fun toUnitZ(lat: Double): Double = sin(lat * DEG_TO_RAD)
}
