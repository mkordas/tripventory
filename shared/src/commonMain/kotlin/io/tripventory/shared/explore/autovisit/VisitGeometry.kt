package io.tripventory.shared.explore.autovisit

import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Conservative zone geometry for automatic-visit profiles.
 *
 * Containment is evaluated on a local equirectangular plane around the fix after shifting the fix by whole turns
 * so it shares the ring's longitude frame; rings may therefore cross the antimeridian with continuous longitudes.
 * The accuracy disc is inflated by [MARGIN_FRACTION] plus [MARGIN_M] so projection error never favours a visit.
 */
object VisitGeometry {
    const val MAX_POSITIONS = 2_000
    const val MIN_RADIUS_M = 10.0
    const val MAX_RADIUS_M = 50_000.0
    private const val MAX_LAT = 85.0
    private const val MAX_SPAN_DEG = 90.0
    private const val MARGIN_FRACTION = 0.01
    private const val MARGIN_M = 1.0
    private const val M_PER_DEG = Geodesic.EARTH_RADIUS_M * PI / 180.0

    /** Null when the zone is usable; otherwise why it must be treated as invalid. */
    fun problem(zone: VisitZone): String? {
        val circle = zone.circle
        val rings = zone.rings
        if ((circle == null) == (rings == null)) return "exactly one of circle or rings is required"
        if (circle != null) {
            if (!circle.lat.isFinite() || abs(circle.lat) > MAX_LAT) return "circle latitude out of range"
            if (!circle.lon.isFinite() || circle.lon !in -180.0..180.0) return "circle longitude out of range"
            if (!(circle.radiusM in MIN_RADIUS_M..MAX_RADIUS_M)) return "circle radius out of range"
            return null
        }
        rings!!
        if (rings.isEmpty()) return "polygon needs an outer ring"
        if (rings.sumOf { it.size } > MAX_POSITIONS) return "polygon has too many positions"
        for (ring in rings) {
            if (ring.size < 4) return "ring needs at least four positions"
            if (ring.any { it.size != 2 || !it[0].isFinite() || !it[1].isFinite() }) return "positions must be [lon, lat]"
            if (ring.first() != ring.last()) return "ring must be closed"
            if (ring.any { abs(it[1]) > MAX_LAT || abs(it[0]) > 360.0 }) return "ring coordinate out of range"
            if (ring.zipWithNext().any { (a, b) -> abs(b[0] - a[0]) >= 180.0 }) return "ring longitudes must be continuous"
        }
        val all = rings.flatten()
        if (all.maxOf { it[0] } - all.minOf { it[0] } >= MAX_SPAN_DEG || all.maxOf { it[1] } - all.minOf { it[1] } >= MAX_SPAN_DEG) {
            return "polygon spans too far"
        }
        val ref = rings[0][0][0]
        if (all.any { abs(it[0] - ref) >= 180.0 }) return "ring longitudes must share one frame"
        for (ring in rings) {
            if (abs(signedArea(ring)) < 1e-12) return "ring has no area"
            if (selfIntersects(ring)) return "ring self-intersects"
        }
        val outer = rings[0]
        for (i in 1 until rings.size) {
            val hole = rings[i]
            if (hole.any { !inRing(outer, it[0], it[1]) } || boundariesIntersect(outer, hole)) {
                return "hole outside outer ring"
            }
            for (j in 1 until i) {
                val other = rings[j]
                if (boundariesIntersect(hole, other) ||
                    inRing(hole, other[0][0], other[0][1]) || inRing(other, hole[0][0], hole[0][1])
                ) return "holes overlap or touch"
            }
        }
        return null
    }

    /** Largest distance across the zone in metres (diameter for circles). */
    fun extentMeters(zone: VisitZone): Double {
        zone.circle?.let { return 2.0 * it.radiusM }
        val outer = zone.rings?.firstOrNull() ?: return Double.POSITIVE_INFINITY
        var best = 0.0
        for (i in outer.indices) for (j in i + 1 until outer.size) {
            best = max(best, Geodesic.distanceMeters(outer[i][1], outer[i][0], outer[j][1], outer[j][0]))
        }
        return best
    }

    /** Entire disc of [radiusM] around [p] lies inside the zone. */
    fun discInside(zone: VisitZone, p: GeoPoint, radiusM: Double): Boolean {
        val r = inflate(radiusM)
        zone.circle?.let { c -> return Geodesic.distanceMeters(p.lat, p.lon, c.lat, c.lon) + r <= c.radiusM }
        val rings = zone.rings ?: return false
        if (farFrom(rings, p, r)) return false
        val plane = Plane(p, rings[0][0][0])
        val projected = rings.map { ring -> ring.map { plane.xy(it) } }
        if (!inProjected(projected[0])) return false
        if (projected.drop(1).any { inProjected(it) }) return false
        return projected.all { minEdgeDistance(it) >= r }
    }

    /** Disc of [radiusM] around [p] does not touch the zone at all. */
    fun discDisjoint(zone: VisitZone, p: GeoPoint, radiusM: Double): Boolean {
        val r = inflate(radiusM)
        zone.circle?.let { c -> return Geodesic.distanceMeters(p.lat, p.lon, c.lat, c.lon) > c.radiusM + r }
        val rings = zone.rings ?: return false
        if (farFrom(rings, p, r)) return true
        val plane = Plane(p, rings[0][0][0])
        val projected = rings.map { ring -> ring.map { plane.xy(it) } }
        val inside = inProjected(projected[0]) && projected.drop(1).none { inProjected(it) }
        return !inside && projected.all { minEdgeDistance(it) > r }
    }

    private fun inflate(radiusM: Double) = radiusM * (1.0 + MARGIN_FRACTION) + MARGIN_M

    /** Cheap reject: the fix is farther from every vertex than the zone extent plus the disc. */
    private fun farFrom(rings: List<List<List<Double>>>, p: GeoPoint, r: Double): Boolean {
        val outer = rings[0]
        val first = outer[0]
        val reach = outer.maxOf { Geodesic.distanceMeters(first[1], first[0], it[1], it[0]) }
        return Geodesic.distanceMeters(p.lat, p.lon, first[1], first[0]) > reach + r + 1_000.0
    }

    private class Plane(p: GeoPoint, refLon: Double) {
        private val lat0 = p.lat
        private val lon0: Double = run {
            var lon = p.lon
            while (lon - refLon > 180.0) lon -= 360.0
            while (refLon - lon > 180.0) lon += 360.0
            lon
        }
        private val kx = M_PER_DEG * cos(lat0 * PI / 180.0)

        fun xy(pos: List<Double>): DoubleArray = doubleArrayOf((pos[0] - lon0) * kx, (pos[1] - lat0) * M_PER_DEG)
    }

    /** Point-in-polygon for the origin (the fix) on the projected ring. */
    private fun inProjected(ring: List<DoubleArray>): Boolean {
        var inside = false
        for (i in 0 until ring.size - 1) {
            val a = ring[i]
            val b = ring[i + 1]
            if ((a[1] > 0.0) != (b[1] > 0.0)) {
                val x = a[0] + (0.0 - a[1]) * (b[0] - a[0]) / (b[1] - a[1])
                if (x > 0.0) inside = !inside
            }
        }
        return inside
    }

    private fun minEdgeDistance(ring: List<DoubleArray>): Double {
        var best = Double.POSITIVE_INFINITY
        for (i in 0 until ring.size - 1) best = min(best, segmentDistance(ring[i], ring[i + 1]))
        return best
    }

    private fun segmentDistance(a: DoubleArray, b: DoubleArray): Double {
        val dx = b[0] - a[0]
        val dy = b[1] - a[1]
        val len2 = dx * dx + dy * dy
        val t = if (len2 == 0.0) 0.0 else ((-a[0]) * dx + (-a[1]) * dy) / len2
        val c = t.coerceIn(0.0, 1.0)
        val x = a[0] + c * dx
        val y = a[1] + c * dy
        return sqrt(x * x + y * y)
    }

    private fun inRing(ring: List<List<Double>>, lon: Double, lat: Double): Boolean {
        var inside = false
        for (i in 0 until ring.size - 1) {
            val a = ring[i]
            val b = ring[i + 1]
            if ((a[1] > lat) != (b[1] > lat)) {
                val x = a[0] + (lat - a[1]) * (b[0] - a[0]) / (b[1] - a[1])
                if (x > lon) inside = !inside
            }
        }
        return inside
    }

    private fun signedArea(ring: List<List<Double>>): Double {
        var sum = 0.0
        for (i in 0 until ring.size - 1) sum += ring[i][0] * ring[i + 1][1] - ring[i + 1][0] * ring[i][1]
        return sum / 2.0
    }

    private fun selfIntersects(ring: List<List<Double>>): Boolean {
        val n = ring.size - 1
        for (i in 0 until n) for (j in i + 1 until n) {
            if (j == i + 1 || (i == 0 && j == n - 1)) continue
            if (segmentsIntersect(ring[i], ring[i + 1], ring[j], ring[j + 1])) return true
        }
        return false
    }

    private fun boundariesIntersect(a: List<List<Double>>, b: List<List<Double>>): Boolean {
        for (i in 0 until a.lastIndex) for (j in 0 until b.lastIndex) {
            if (segmentsIntersect(a[i], a[i + 1], b[j], b[j + 1])) return true
        }
        return false
    }

    private fun segmentsIntersect(a: List<Double>, b: List<Double>, c: List<Double>, d: List<Double>): Boolean {
        fun orient(p: List<Double>, q: List<Double>, r: List<Double>) =
            (q[0] - p[0]) * (r[1] - p[1]) - (q[1] - p[1]) * (r[0] - p[0])
        if (max(a[0], b[0]) < min(c[0], d[0]) || max(c[0], d[0]) < min(a[0], b[0]) ||
            max(a[1], b[1]) < min(c[1], d[1]) || max(c[1], d[1]) < min(a[1], b[1])
        ) return false
        val o1 = orient(a, b, c)
        val o2 = orient(a, b, d)
        val o3 = orient(c, d, a)
        val o4 = orient(c, d, b)
        return o1 * o2 <= 0.0 && o3 * o4 <= 0.0
    }
}
