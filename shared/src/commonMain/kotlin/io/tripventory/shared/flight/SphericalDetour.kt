package io.tripventory.shared.flight

import io.tripventory.shared.domain.GeoCoordinate
import kotlin.math.*

private const val DEG = PI / 180
private const val EARTH_KM = 6371.0
private const val EPS = 1e-11
private const val TURN = 2 * PI

private data class Vector(val x: Double, val y: Double, val z: Double) {
    operator fun plus(b: Vector) = Vector(x + b.x, y + b.y, z + b.z)
    operator fun times(k: Double) = Vector(x * k, y * k, z * k)
    fun dot(b: Vector) = x * b.x + y * b.y + z * b.z
    fun cross(b: Vector) = Vector(y * b.z - z * b.y, z * b.x - x * b.z, x * b.y - y * b.x)
    fun length() = sqrt(dot(this))
    fun unit() = this * (1 / length())
    fun coordinate() = GeoCoordinate((atan2(z, hypot(x, y)) / DEG).coerceIn(-90.0, 90.0), (atan2(y, x) / DEG).coerceIn(-180.0, 180.0))
}

private fun GeoCoordinate.vector(): Vector {
    val a = latitude * DEG
    val b = longitude * DEG
    return Vector(cos(a) * cos(b), cos(a) * sin(b), sin(a))
}

internal data class Airspace(
    val centre: GeoCoordinate, val coreKm: Double, val radiusKm: Double, val longBypass: Boolean = false
)

// Both kinds of edge are h + u cos(t) + v sin(t), with t in [0, sweep].
private class Arc(val h: Vector, val u: Vector, val v: Vector, val sweep: Double, val rim: Int? = null) {
    val length = sweep * u.length()
    fun at(t: Double) = h + u * cos(t) + v * sin(t)
    fun heading(t: Double) = (v * cos(t) + u * -sin(t)).unit()
    fun reverse() = Arc(h, at(sweep) + h * -1.0, heading(sweep) * -u.length(), sweep, rim)

    // Integral of (eastward heading × cos latitude) over the arc, i.e. ∫(x dy − y dx).
    // This stays continuous across the date line and goes to zero at the pole.
    fun eastward() = h.cross(at(sweep) + at(0.0) * -1.0).z + u.cross(v).z * sweep

    fun enters(cap: Cap): Boolean {
        val x = u.dot(cap.c)
        val y = v.dot(cap.c)
        val peak = atan2(y, x).let { if (it < 0) it + TURN else it }
        val high = if (peak <= sweep) hypot(x, y) else max(x, x * cos(sweep) + y * sin(sweep))
        return high + h.dot(cap.c) > cap.cosR + EPS
    }

    // Only called on the direct minor great circle. Its endpoints are outside every cap.
    fun coreInterval(cap: Cap): Pair<Double, Double>? {
        val x = u.dot(cap.c)
        val y = v.dot(cap.c)
        val peak = atan2(y, x)
        val amplitude = hypot(x, y)
        if (peak !in 0.0..sweep || amplitude <= cap.coreCos + EPS) return null
        val half = acos(cap.coreCos / amplitude)
        return peak - half to peak + half
    }
}

private fun line(a: Vector, b: Vector): Arc? {
    val axis = a.cross(b)
    if (axis.length() < 1e-8) return null
    return Arc(Vector(0.0, 0.0, 0.0), a, axis.unit().cross(a), atan2(axis.length(), a.dot(b)))
}

internal fun crossesAirspace(origin: GeoCoordinate, destination: GeoCoordinate, areas: List<Airspace>): Boolean {
    val a = origin.vector()
    val b = destination.vector()
    val direct = line(a, b)
    return areas.any {
        val cap = Cap(it)
        max(cap.c.dot(a), cap.c.dot(b)) >= cap.cosR - EPS || (direct != null && direct.enters(cap))
    }
}

private class Node(val point: Vector) {
    val edges = mutableListOf<Edge>()
    fun connect(other: Node, arc: Arc) {
        edges.add(Edge(this, other, arc))
        other.edges.add(Edge(other, this, arc.reverse()))
    }
}

private class Edge(val from: Node, val to: Node, val arc: Arc)

private class Cap(space: Airspace) {
    val longBypass = space.longBypass
    val c = space.centre.vector()
    val sinR = sin(space.radiusKm / EARTH_KM)
    val cosR = cos(space.radiusKm / EARTH_KM)
    val coreCos = cos(space.coreKm / EARTH_KM)
    val contacts = mutableListOf<Node>()

    fun contact(p: Vector): Node {
        if (sinR == 0.0) return contacts.single()
        return Node(p).also { contacts.add(it) }
    }

    fun connectRim(index: Int, caps: List<Cap>) {
        if (contacts.size < 2) return
        val h = c * cosR
        val axis = contacts.first().point + h * -1.0
        val side = c.cross(axis)
        fun angle(n: Node) = atan2(side.dot(n.point), axis.dot(n.point))
        contacts.sortBy(::angle)
        for ((i, start) in contacts.withIndex()) {
            val end = contacts[(i + 1) % contacts.size]
            val sweep = angle(end) - angle(start) + if (i == contacts.lastIndex) TURN else 0.0
            val u = start.point + h * -1.0
            val arc = Arc(h, u, c.cross(u), sweep, index)
            if (sweep > EPS && caps.none(arc::enters)) start.connect(end, arc)
        }
    }
}

// Solve n·a = sin(ra), n·b = ±sin(rb), |n| = 1 in an orthonormal basis.
// A zero-radius cap is an airport. Only the finite tangent segment must be clear.
private fun connectTangents(a: Cap, b: Cap, caps: List<Cap>) {
    val cross = a.c.cross(b.c)
    val separation = cross.length()
    if (separation < EPS) return
    val z = cross.unit()
    val y = z.cross(a.c)
    for (sign in listOf(1, -1)) {
        if (sign < 0 && a.sinR * b.sinR == 0.0) continue
        val f = a.sinR
        val g = sign * b.sinR
        val k = (g - f * a.c.dot(b.c)) / separation
        val square = 1 - f * f - k * k
        if (square <= EPS) continue
        for (side in listOf(1, -1)) {
            val normal = a.c * f + y * k + z * (side * sqrt(square))
            val p = (a.c + normal * -f).unit()
            val q = (b.c + normal * -g).unit()
            val arc = line(p, q) ?: continue
            if (caps.none(arc::enters)) a.contact(p).connect(b.contact(q), arc)
        }
    }
}

private fun shortest(start: Node, end: Node, limit: Double, wind: Double = 0.0): List<Arc>? {
    val costs = mutableMapOf(start to 0.0)
    val previous = mutableMapOf<Node, Edge>()
    val frontier = linkedSetOf(start)
    while (frontier.isNotEmpty()) {
        val node = frontier.minBy(costs::getValue)
        frontier.remove(node)
        if (node == end) break
        for (edge in node.edges) {
            val bias = if (wind == 0.0) 0.0 else wind * edge.arc.eastward()
            val cost = costs.getValue(node) + edge.arc.length - bias
            if (cost < (costs[edge.to] ?: Double.POSITIVE_INFINITY) && cost <= limit) {
                previous[edge.to] = edge
                costs[edge.to] = cost
                frontier.add(edge.to)
            }
        }
    }
    if (previous[end] == null) return null
    return generateSequence(previous[end]) { previous[it.from] }.map { it.arc }.toList().asReversed()
}

private fun List<Arc>.valid(): Boolean {
    val visited = mutableSetOf<Int>()
    var previous: Arc? = null
    var sweep = 0.0
    for (arc in this) {
        val last = previous
        if (last != null && last.heading(last.sweep).dot(arc.heading(0.0)) < 0.999999) return false
        if (arc.rim != null) {
            if (last?.rim != arc.rim) {
                if (!visited.add(arc.rim)) return false
                sweep = 0.0
            }
            sweep += arc.sweep
            if (sweep >= PI) return false
        }
        previous = arc
    }
    // Exposed rims cannot cross other edges. Check for loops between straight legs.
    val legs = filter { it.rim == null }
    fun Arc.contains(p: Vector) = atan2(v.dot(p), u.dot(p)) in 0.0..sweep
    for ((i, a) in legs.withIndex()) for (j in 0 until i) {
        val b = legs[j]
        val p = a.u.cross(a.v).cross(b.u.cross(b.v))
        if (p.length() < EPS) return false
        if (a.contains(p) && b.contains(p) || a.contains(p * -1.0) && b.contains(p * -1.0)) return false
    }
    return true
}

/** Null preserves the existing great circle. All costs and intervals are in radians. */
internal fun sphericalDetour(
    origin: GeoCoordinate, destination: GeoCoordinate, active: List<Airspace>, uncertain: List<Airspace>,
    wind: Double = 0.0
): List<GeoCoordinate>? {
    val a = origin.vector()
    val b = destination.vector()
    val direct = line(a, b) ?: return null
    if (PI - direct.length < 1e-6) return null
    val obstacles = active.map(::Cap)
    if (obstacles.any { max(it.c.dot(a), it.c.dot(b)) >= it.cosR - EPS }) return null
    var evidence = 0.0
    var covered = 0.0
    for ((start, end) in obstacles.mapNotNull(direct::coreInterval).sortedBy { it.first }) {
        evidence += max(0.0, end - max(start, covered))
        covered = max(covered, end)
    }
    if (evidence <= EPS) return null
    // A long barrier can require backtracking even for a relatively short crossing.
    val longBypass = obstacles.any { it.longBypass && direct.coreInterval(it) != null }
    val limit = direct.length + min(if (longBypass) 2 * evidence else evidence, direct.length / 2)
    // Triangle inequality excludes distant caps from every path within the budget.
    val caps = obstacles.filter { cap ->
        fun distance(p: Vector) = acos(p.dot(cap.c).coerceIn(-1.0, 1.0))
        distance(a) + distance(b) - 2 * acos(cap.cosR) <= limit + EPS
    }
    fun airport(p: GeoCoordinate) = Cap(Airspace(p, 0.0, 0.0)).apply { contacts.add(Node(c)) }
    val start = airport(origin)
    val end = airport(destination)
    val objects = caps + start + end
    for (i in caps.indices) for (j in i + 1 until objects.size) connectTangents(objects[i], objects[j], caps)
    caps.forEachIndexed { index, cap -> cap.connectRim(index, caps) }
    val source = start.contacts.single()
    val target = end.contacts.single()
    val baseline = shortest(source, target, limit) ?: return null
    val veto = uncertain.map(::Cap)
    fun List<Arc>.clear() = valid() && veto.none { cap -> any { it.enters(cap) } }
    if (!baseline.valid()) return null
    val crossedUncertain = veto.any { cap -> baseline.any { it.enters(cap) } }
    if (crossedUncertain) {
        // Uncertain areas may shape a confirmed detour, never trigger or erase it.
        // Retry once without increasing the distance budget. Keep the valid baseline
        // if the extra obstacles block an endpoint or make the bypass excessive.
        val guards = uncertain.map { it.copy(coreKm = 0.0, longBypass = false) }
        sphericalDetour(origin, destination, active + guards, emptyList(), wind)?.let { return it }
    }
    // Only switch between genuinely different corridors when their lengths are close.
    // On fallback after an unresolvable uncertain retry, enforce confirmed validity only.
    val path = if (wind == 0.0) baseline else {
        val polar = Cap(Airspace(GeoCoordinate(90.0, 0.0), 0.0, 15 * DEG * EARTH_KM))
        shortest(source, target, Double.POSITIVE_INFINITY, wind)?.takeIf {
            it.any { arc -> arc.enters(polar) } != baseline.any { arc -> arc.enters(polar) } &&
                it.sumOf(Arc::length) <= min(limit, baseline.sumOf(Arc::length) * 1.06) &&
                (if (crossedUncertain) it.valid() else it.clear())
        } ?: baseline
    }
    return buildList {
        add(origin)
        for (arc in path) {
            val step = if (arc.rim == null) 1.0 else 3.0
            val count = ceil(arc.sweep / (step * DEG)).toInt()
            for (i in 1..count) add(arc.at(arc.sweep * i / count).coordinate())
        }
        this[lastIndex] = destination
    }
}
