package io.tripventory.compose.mappamundi

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** The roof includes limb closure; walls and special-case coastline strokes include only real visible geographic edges. */
internal class GlobeClippedRing(
    val roof: FloatArray,
    val wallEdges: FloatArray,
    val complement: FloatArray? = null,
)

private class HorizonPoints(initialCapacity: Int) {
    private var values = FloatArray(initialCapacity.coerceAtLeast(8))
    private var size = 0

    fun add(x: Double, y: Double) {
        if (size + 2 > values.size) values = values.copyOf(values.size * 2)
        values[size++] = x.toFloat()
        values[size++] = y.toFloat()
    }

    fun toArray(): FloatArray = values.copyOf(size)
}

private class RimPoint(val x: Double, val y: Double) {
    val angle get() = atan2(y, x)
}

/** Exact intersection of a minor great-circle edge with the hemisphere plane.
 * A normalized chord combination lies on that same great circle. */
private fun limbIntersection(ring: FloatArray, a: Int, b: Int): RimPoint? {
    val az = ring[a + 2].toDouble()
    val bz = ring[b + 2].toDouble()
    val t = az / (az - bz)
    val x = ring[a] + (ring[b] - ring[a]).toDouble() * t
    val y = ring[a + 1] + (ring[b + 1] - ring[a + 1]).toDouble() * t
    val length = hypot(x, y)
    // An exactly antipodal edge does not define a unique shorter great circle.
    return if (length <= 1e-10) null else RimPoint(x / length, y / length)
}

private fun turn(from: Double, to: Double): Double = atan2(sin(to - from), cos(to - from))

private fun HorizonPoints.arc(from: RimPoint, sweep: Double, to: RimPoint) {
    // Fixed angular sampling, independent of how densely the hidden coast was digitised.
    val segments = ceil(abs(sweep) / (PI / 36)).toInt().coerceIn(1, 144)
    for (step in 1 until segments) {
        val angle = from.angle + sweep * step / segments
        add(cos(angle), sin(angle))
    }
    add(to.x, to.y)
}

/** Clip a small geographic exterior ring in view coordinates (x right, y down, z forward).
 * Visible segments keep their exact limb intersections. Hidden runs are retracted onto the limb,
 * preserving their signed angular sweep rather than projecting each hidden vertex as a new coast.
 * This handles multiple visible chains using nonzero fill winding. Exact antipodal edges are ambiguous
 * and are omitted rather than inventing a crossing; an antipodal hidden vertex uses the shorter limb
 * arc. Country outlines are smaller-area spherical rings, not arbitrary >hemisphere polygons.
 */
internal fun clipGlobeRing(ring: FloatArray, includeWalls: Boolean = false): GlobeClippedRing? {
    require(ring.size % 3 == 0)
    if (ring.size < 9) return null
    val first = (ring.indices step 3).firstOrNull { ring[it + 2] > 0f } ?: return null
    if ((ring.indices step 3).all { ring[it + 2] >= 0f }) {
        // The usual foreground case needs neither a clipping buffer nor rim trigonometry.
        val roof = FloatArray(ring.size / 3 * 2) { i -> ring[i / 2 * 3 + i % 2] }
        val walls = if (!includeWalls) FloatArray(0) else FloatArray(ring.size / 3 * 4) { i ->
            val vertex = (i / 4 + if (i % 4 >= 2) 1 else 0) % (ring.size / 3)
            ring[vertex * 3 + i % 2]
        }
        return GlobeClippedRing(roof, walls)
    }
    val roof = HorizonPoints(ring.size / 3 * 2)
    val walls = HorizonPoints(ring.size / 3 * 4)
    fun point(index: Int) = RimPoint(ring[index].toDouble(), ring[index + 1].toDouble())
    fun edge(a: RimPoint, b: RimPoint) {
        walls.add(a.x, a.y)
        walls.add(b.x, b.y)
    }

    val start = point(first)
    roof.add(start.x, start.y)
    var previous = first
    var rim: RimPoint? = null
    var firstRim: RimPoint? = null
    var lastAngle = 0.0
    var sweep = 0.0
    var ambiguous = false
    fun follow(hidden: RimPoint) {
        if (hypot(hidden.x, hidden.y) <= 1e-8) {
            ambiguous = true
            return
        }
        val angle = hidden.angle
        val delta = turn(lastAngle, angle)
        if (abs(abs(delta) - PI) < 1e-8) ambiguous = true
        sweep += delta
        lastAngle = angle
    }

    repeat(ring.size / 3) {
        val current = (previous + 3) % ring.size
        val wasVisible = ring[previous + 2] >= 0f
        val isVisible = ring[current + 2] >= 0f
        when {
            wasVisible && isVisible -> {
                val end = point(current)
                edge(point(previous), end)
                roof.add(end.x, end.y)
            }
            wasVisible -> {
                val crossing = limbIntersection(ring, previous, current) ?: return null
                edge(point(previous), crossing)
                roof.add(crossing.x, crossing.y)
                rim = crossing
                if (firstRim == null) firstRim = crossing
                lastAngle = crossing.angle
                sweep = 0.0
                ambiguous = false
                follow(point(current))
            }
            !isVisible -> follow(point(current))
            else -> {
                val from = checkNotNull(rim)
                val crossing = limbIntersection(ring, previous, current) ?: return null
                val end = point(current)
                follow(crossing)
                roof.arc(from, if (ambiguous) turn(from.angle, crossing.angle) else sweep, crossing)
                edge(crossing, end)
                roof.add(end.x, end.y)
                rim = null
            }
        }
        previous = current
    }

    // Retraction of a ring containing the back antipode can wind the entire disk
    // in the wrong direction. Correct the nonzero winding with a bounded limb
    // loop as a separate closed contour. A bridge would cancel for nonzero
    // fill but would still paint a false coastal stroke through the roof.
    var complement: FloatArray? = null
    val crossing = firstRim
    if (crossing != null) {
        val winding = windingAtCentre(roof.toArray())
        if (abs(winding) > PI) {
            val orientation = smallerSphericalArea(ring)
            if (orientation * winding < 0.0) {
                val limb = HorizonPoints(146)
                limb.add(crossing.x, crossing.y)
                limb.arc(crossing, if (orientation > 0.0) 2 * PI else -2 * PI, crossing)
                complement = limb.toArray()
            }
        }
    }
    return GlobeClippedRing(
        roof.toArray(), if (includeWalls || complement != null) walls.toArray() else FloatArray(0), complement,
    )
}

/** A tiny offset avoids an undefined winding query at an exact central boundary vertex. */
private fun windingAtCentre(ring: FloatArray): Double {
    var winding = 0.0
    var previous = ring.size - 2
    for (i in ring.indices step 2) {
        val ax = ring[previous] - 1e-7
        val ay = ring[previous + 1] - 2e-7
        val bx = ring[i] - 1e-7
        val by = ring[i + 1] - 2e-7
        winding += atan2(ax * by - ay * bx, ax * bx + ay * by)
        previous = i
    }
    return winding
}

/** Signed solid angle of a unit-vector ring, choosing the smaller spherical region. */
private fun smallerSphericalArea(ring: FloatArray): Double {
    val ax = ring[0].toDouble()
    val ay = ring[1].toDouble()
    val az = ring[2].toDouble()
    var area = 0.0
    for (i in 3 until ring.size - 3 step 3) {
        val bx = ring[i].toDouble()
        val by = ring[i + 1].toDouble()
        val bz = ring[i + 2].toDouble()
        val cx = ring[i + 3].toDouble()
        val cy = ring[i + 4].toDouble()
        val cz = ring[i + 5].toDouble()
        val det = ax * (by * cz - bz * cy) + ay * (bz * cx - bx * cz) + az * (bx * cy - by * cx)
        val denominator = 1 + ax * bx + ay * by + az * bz + bx * cx + by * cy + bz * cz + cx * ax + cy * ay + cz * az
        area += 2 * atan2(det, denominator)
    }
    while (area > 2 * PI) area -= 4 * PI
    while (area < -2 * PI) area += 4 * PI
    return area
}
