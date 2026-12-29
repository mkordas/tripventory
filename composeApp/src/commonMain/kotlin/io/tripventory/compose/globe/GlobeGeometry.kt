package io.tripventory.compose.globe

import androidx.compose.ui.graphics.Path
import io.tripventory.compose.map.WorldMapRing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One territory outline on the unit sphere. [weights] hold the simplification error (radians) that removing each
 * vertex would cause, so any level of detail is a threshold on the same data instead of a second asset.
 */
internal class GlobeRing(
    val key: String,
    val xyz: FloatArray,
    val weights: FloatArray,
    /** Bit 1: on the antimeridian cut, bit 2: on the polar cut, bits 3 and 4: on a side of a square. Edges between two such vertices are not coastline. */
    val seams: ByteArray,
    val center: GlobeVector,
    val radius: Double,
) {
    val vertexCount: Int get() = weights.size
}

internal object GlobeRings {
    private const val MAX_EDGE_DEGREES = 2.0
    private const val SEAM_ANTIMERIDIAN = 1
    private const val SEAM_POLE = 2
    private const val SEAM_MERIDIAN = 4
    private const val SEAM_PARALLEL = 8

    /** Converts the canonical territory outlines; keeps their order, keys and every vertex. */
    fun build(rings: List<WorldMapRing>): List<GlobeRing> = rings.mapNotNull(::build)

    /** @param square sides in degrees of the squares that larger land is cut into, or 0. An edge along such a side is not coastline. */
    fun build(ring: WorldMapRing, square: Int = 0): GlobeRing? {
        val source = ring.coordinates
        val n = source.size / 2
        if (n < 3) return null
        val points = ArrayList<GlobeVector>(n + 16)
        val seams = ArrayList<Int>(n + 16)
        fun add(lon: Double, lat: Double) {
            val p = GlobeVector.of(lat, lon)
            if (points.isNotEmpty() && (points.last() - p).length < 1e-7) return
            points += p
            seams += (if (abs(lon) >= 179.99) SEAM_ANTIMERIDIAN else 0) or (if (abs(lat) >= 89.9) SEAM_POLE else 0) or
                (if (square > 0 && lon % square == 0.0) SEAM_MERIDIAN else 0) or (if (square > 0 && lat % square == 0.0) SEAM_PARALLEL else 0)
        }
        for (i in 0 until n) {
            val lon = source[i * 2].toDouble()
            val lat = source[i * 2 + 1].toDouble()
            val j = (i + 1) % n
            val dLon = source[j * 2] - lon
            val dLat = source[j * 2 + 1] - lat
            // Outlines are straight in longitude/latitude (the 49th parallel is a parallel, not a great circle).
            val steps = ceil(max(abs(dLon), abs(dLat)) / MAX_EDGE_DEGREES).toInt().coerceAtLeast(1)
            for (s in 0 until steps) add(lon + dLon * s / steps, lat + dLat * s / steps)
        }
        while (points.size > 1 && (points.last() - points.first()).length < 1e-7) {
            points.removeAt(points.lastIndex)
            seams.removeAt(seams.lastIndex)
        }
        if (points.size < 3) return null
        val sum = points.fold(GlobeVector(0.0, 0.0, 0.0)) { acc, p -> acc + p }
        val center = sum.normalized(points.first())
        var area = GlobeVector(0.0, 0.0, 0.0)
        for (i in points.indices) area += points[i] cross points[(i + 1) % points.size]
        // Every ring runs counter-clockwise seen from space, so overlapping outlines merge under a non-zero fill.
        if ((area dot center) < 0) {
            points.reverse()
            seams.reverse()
        }
        val radius = points.maxOf { GlobeVector.angle(center, it) }
        val xyz = FloatArray(points.size * 3)
        points.forEachIndexed { i, p ->
            xyz[i * 3] = p.x.toFloat(); xyz[i * 3 + 1] = p.y.toFloat(); xyz[i * 3 + 2] = p.z.toFloat()
        }
        return GlobeRing(ring.countryKey, xyz, simplificationWeights(points), ByteArray(seams.size) { seams[it].toByte() }, center, radius)
    }

    /** Douglas-Peucker run once to exhaustion, recording at which tolerance each vertex would disappear. */
    private fun simplificationWeights(points: List<GlobeVector>): FloatArray {
        val n = points.size
        val weights = FloatArray(n)
        var far = 0
        for (i in 1 until n) if ((points[i] - points[0]).length > (points[far] - points[0]).length) far = i
        weights[0] = Float.MAX_VALUE
        weights[far] = Float.MAX_VALUE
        val stack = ArrayDeque<Triple<Int, Int, Float>>()
        stack += Triple(0, far, Float.MAX_VALUE)
        stack += Triple(far, n, Float.MAX_VALUE)
        while (stack.isNotEmpty()) {
            val (a, b, parent) = stack.removeLast()
            if (b - a < 2) continue
            val pa = points[a]
            val ab = points[b % n] - pa
            val len2 = ab dot ab
            var best = -1.0
            var index = a + 1
            for (i in a + 1 until b) {
                val ap = points[i] - pa
                val t = if (len2 < 1e-18) 0.0 else ((ap dot ab) / len2).coerceIn(0.0, 1.0)
                val d = (ap - ab * t).length
                if (d > best) { best = d; index = i }
            }
            val weight = min(parent, best.toFloat())
            weights[index] = weight
            stack += Triple(a, index, weight)
            stack += Triple(index, b, weight)
        }
        return weights
    }
}

/**
 * Projects sphere outlines into screen paths for one [view]. Handles the horizon (hidden parts slide along the limb),
 * outlines that wrap around the far side, and surface passing behind a low chase camera. Buffers are reused.
 */
internal class GlobePathProjector {
    private lateinit var view: GlobeView
    private var ex = 0.0; private var ey = 0.0; private var ez = 0.0
    private lateinit var axisA: GlobeVector
    private lateinit var axisB: GlobeVector
    private lateinit var limbCenter: GlobeVector
    private var limbRadius = 0.0
    private var near = 1e-3

    private var buffer = DoubleArray(3 * 512)
    private var edges = BooleanArray(512)
    private var count = 0
    private var clipped = DoubleArray(3 * 512)
    private var clippedEdges = BooleanArray(512)
    private var clippedCount = 0
    private var needsNearClip = false
    private var azimuth = 0.0

    /** Vertices sent to the last frame's paths; reported by the benchmark. */
    var emittedVertices = 0
        private set

    fun begin(view: GlobeView) {
        this.view = view
        ex = view.eye.x; ey = view.eye.y; ez = view.eye.z
        val frame = GlobeTangentFrame(view.eyeDirection)
        axisA = frame.east
        axisB = frame.north
        limbCenter = view.eyeDirection * (1 / view.distance)
        limbRadius = sqrt(view.distanceSquaredMinusOne) / view.distance
        near = min(0.02, view.pose.range * 0.08)
        emittedVertices = 0
    }

    /** Appends the visible part of [ring]; [stroke] receives only real outline, never horizon or map-cut edges. */
    fun appendRing(ring: GlobeRing, fill: Path?, stroke: Path?, tolerancePx: Double): Boolean {
        val toCenter = GlobeVector.angle(ring.center, view.eyeDirection)
        if (toCenter - ring.radius > view.horizonAngle) return false
        val distance = max((ring.center - view.eye).length - ring.radius, view.distance - 1)
        val pixelsPerRadian = view.focalPx / distance
        if (ring.radius * pixelsPerRadian < 0.35) return false
        if (isOutsideViewport(ring.center, ring.radius)) return false
        val fullyVisible = toCenter + ring.radius < view.horizonAngle - 1e-3
        val tolerance = (tolerancePx / pixelsPerRadian).toFloat()

        count = 0
        needsNearClip = false
        val xyz = ring.xyz
        val weights = ring.weights
        val n = ring.vertexCount
        var previous = n - 1
        while (previous > 0 && weights[previous] < tolerance) previous--
        var winding = 0.0
        var kept = 0
        var px = xyz[previous * 3].toDouble(); var py = xyz[previous * 3 + 1].toDouble(); var pz = xyz[previous * 3 + 2].toDouble()
        var ps = px * ex + py * ey + pz * ez - 1
        var pa = if (fullyVisible) 0.0 else azimuthOf(px, py, pz)
        azimuth = pa
        for (i in 0 until n) {
            if (weights[i] < tolerance) continue
            kept++
            val x = xyz[i * 3].toDouble(); val y = xyz[i * 3 + 1].toDouble(); val z = xyz[i * 3 + 2].toDouble()
            val outline = (ring.seams[i].toInt() and ring.seams[previous].toInt()) == 0
            if (fullyVisible) {
                emit(x, y, z, outline)
            } else {
                val s = x * ex + y * ey + z * ez - 1
                val a = azimuthOf(x, y, z)
                winding += shortest(a - pa)
                if (ps >= 0 && s >= 0) {
                    emit(x, y, z, outline)
                } else {
                    val t = if ((ps >= 0) != (s >= 0)) ps / (ps - s) else 0.0
                    val crossing = azimuthOf(px + (x - px) * t, py + (y - py) * t, pz + (z - pz) * t)
                    if (ps >= 0) {
                        azimuth = crossing
                        emitLimb(crossing, outline)
                        arcTo(a)
                    } else if (s < 0) {
                        arcTo(a)
                    } else {
                        arcTo(crossing)
                        emit(x, y, z, outline)
                    }
                }
                ps = s; pa = a
            }
            px = x; py = y; pz = z
            previous = i
        }
        if (kept < 3 || count < 3) return false
        flush(fill, stroke)
        // An outline around the far-side point turns the visible disc inside out; one full limb loop restores it.
        if (!fullyVisible && winding < -PI) appendLimb(fill)
        return true
    }

    /** The Earth's outline as seen by the camera. */
    fun appendLimb(path: Path?) {
        count = 0
        needsNearClip = false
        for (i in 0 until LIMB_STEPS) emitLimb(2 * PI * i / LIMB_STEPS, true)
        flush(path, null)
    }

    /** Small circle of angular [radius] around [center], used for the twilight bands of the gradient fallback. */
    fun appendCap(center: GlobeVector, radius: Double, path: Path) {
        val frame = GlobeTangentFrame(center)
        val points = List(CAP_STEPS) { i ->
            val a = 2 * PI * i / CAP_STEPS
            center * cos(radius) + (frame.east * cos(a) + frame.north * sin(a)) * sin(radius)
        }
        val xyz = FloatArray(CAP_STEPS * 3)
        points.forEachIndexed { i, p -> xyz[i * 3] = p.x.toFloat(); xyz[i * 3 + 1] = p.y.toFloat(); xyz[i * 3 + 2] = p.z.toFloat() }
        val ring = GlobeRing("", xyz, FloatArray(CAP_STEPS) { Float.MAX_VALUE }, ByteArray(CAP_STEPS), center, radius)
        if (!appendRing(ring, path, null, 0.0) && GlobeVector.angle(center, view.eyeDirection) + view.horizonAngle < radius) appendLimb(path)
    }

    /** Appends a line, hiding everything beyond the horizon. Returns true when any part is on the near side. */
    fun appendLine(points: List<GlobeVector>, path: Path): Boolean {
        var drawn = false
        var previous: GlobeVector? = null
        var penDown = false
        for (p in points) {
            val a = previous
            previous = p
            if (a == null) continue
            val sa = (a dot view.eye) - 1
            val sb = (p dot view.eye) - 1
            if (sa < 0 && sb < 0) { penDown = false; continue }
            var from = if (sa < 0) (a + (p - a) * (sa / (sa - sb))).normalized() else a
            var to = if (sb < 0) (a + (p - a) * (sa / (sa - sb))).normalized() else p
            val da = view.depth(from)
            val db = view.depth(to)
            if (da < near && db < near) { penDown = false; continue }
            val cutStart = da < near
            val cutEnd = db < near
            if (cutStart) from += (to - from) * ((near - da) / (db - da))
            if (cutEnd) to = from + (to - from) * ((view.depth(from) - near) / (view.depth(from) - db))
            val start = view.project(from) ?: continue
            val end = view.project(to) ?: continue
            if (!penDown || sa < 0 || cutStart) path.moveTo(start.x, start.y)
            path.lineTo(end.x, end.y)
            emittedVertices++
            penDown = sb >= 0 && !cutEnd
            drawn = true
        }
        return drawn
    }

    private fun isOutsideViewport(center: GlobeVector, radius: Double): Boolean {
        val depth = view.depth(center)
        val reach = radius * 1.05
        if (depth < reach + near) return false
        val at = view.project(center) ?: return false
        val r = (view.focalPx * reach / (depth - reach)).toFloat() + 4f
        return at.x + r < 0 || at.y + r < 0 || at.x - r > view.size.width || at.y - r > view.size.height
    }

    private fun azimuthOf(x: Double, y: Double, z: Double): Double =
        atan2(x * axisB.x + y * axisB.y + z * axisB.z, x * axisA.x + y * axisA.y + z * axisA.z)

    private fun shortest(delta: Double): Double = when {
        delta > PI -> delta - 2 * PI
        delta < -PI -> delta + 2 * PI
        else -> delta
    }

    private fun arcTo(target: Double) {
        val delta = shortest(target - azimuth)
        val steps = ceil(abs(delta) / LIMB_ARC).toInt()
        val from = azimuth
        for (i in 1..steps) emitLimb(from + delta * i / steps, false)
        azimuth = target
    }

    private fun emitLimb(a: Double, edge: Boolean) {
        val c = cos(a) * limbRadius
        val s = sin(a) * limbRadius
        emit(
            limbCenter.x + axisA.x * c + axisB.x * s,
            limbCenter.y + axisA.y * c + axisB.y * s,
            limbCenter.z + axisA.z * c + axisB.z * s,
            edge,
        )
    }

    private fun emit(x: Double, y: Double, z: Double, edge: Boolean) {
        if (count * 3 + 3 > buffer.size) {
            buffer = buffer.copyOf(buffer.size * 2)
            edges = edges.copyOf(edges.size * 2)
        }
        buffer[count * 3] = x; buffer[count * 3 + 1] = y; buffer[count * 3 + 2] = z
        edges[count] = edge
        if (depth(x, y, z) < near) needsNearClip = true
        count++
    }

    private fun depth(x: Double, y: Double, z: Double): Double {
        val l = view.look
        return (x - ex) * l.x + (y - ey) * l.y + (z - ez) * l.z
    }

    private fun emitClipped(x: Double, y: Double, z: Double, edge: Boolean) {
        if (clippedCount * 3 + 3 > clipped.size) {
            clipped = clipped.copyOf(clipped.size * 2)
            clippedEdges = clippedEdges.copyOf(clippedEdges.size * 2)
        }
        clipped[clippedCount * 3] = x; clipped[clippedCount * 3 + 1] = y; clipped[clippedCount * 3 + 2] = z
        clippedEdges[clippedCount++] = edge
    }

    /** Sutherland-Hodgman against the near plane. */
    private fun clipNear() {
        clippedCount = 0
        var j = count - 1
        var jd = depth(buffer[j * 3], buffer[j * 3 + 1], buffer[j * 3 + 2])
        for (i in 0 until count) {
            val x = buffer[i * 3]; val y = buffer[i * 3 + 1]; val z = buffer[i * 3 + 2]
            val d = depth(x, y, z)
            if ((d >= near) != (jd >= near)) {
                val t = (near - jd) / (d - jd)
                val jx = buffer[j * 3]; val jy = buffer[j * 3 + 1]; val jz = buffer[j * 3 + 2]
                emitClipped(jx + (x - jx) * t, jy + (y - jy) * t, jz + (z - jz) * t, edges[i] && jd >= near)
            }
            if (d >= near) emitClipped(x, y, z, edges[i])
            j = i; jd = d
        }
    }

    private fun flush(fill: Path?, stroke: Path?) {
        val source: DoubleArray
        val marks: BooleanArray
        val n: Int
        if (needsNearClip) {
            clipNear()
            source = clipped; marks = clippedEdges; n = clippedCount
        } else {
            source = buffer; marks = edges; n = count
        }
        if (n < 3) return
        val r = view.right; val u = view.up; val l = view.look
        val cx = view.opticalCenter.x; val cy = view.opticalCenter.y
        var firstX = 0f; var firstY = 0f
        var penDown = false
        for (i in 0 until n) {
            val x = source[i * 3] - ex; val y = source[i * 3 + 1] - ey; val z = source[i * 3 + 2] - ez
            val k = view.focalPx / max(x * l.x + y * l.y + z * l.z, 1e-6)
            val sx = (cx + k * (x * r.x + y * r.y + z * r.z)).toFloat()
            val sy = (cy - k * (x * u.x + y * u.y + z * u.z)).toFloat()
            if (i == 0) {
                firstX = sx; firstY = sy
                fill?.moveTo(sx, sy)
                stroke?.moveTo(sx, sy)
                penDown = true
            } else {
                fill?.lineTo(sx, sy)
                if (marks[i]) {
                    if (penDown) stroke?.lineTo(sx, sy)
                } else {
                    stroke?.moveTo(sx, sy)
                }
            }
        }
        if (marks[0]) stroke?.lineTo(firstX, firstY)
        fill?.close()
        emittedVertices += n
    }

    private companion object {
        const val LIMB_STEPS = 144
        const val CAP_STEPS = 120
        const val LIMB_ARC = PI / 60
    }
}
