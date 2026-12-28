package io.tripventory.compose.fingerprint

import io.tripventory.compose.map.WorldMapRing
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * One territory outline prepared for the fingerprint: projected about its own centre (equal area, north up, y down),
 * scaled so that the main landmass has a mean radius of one.
 *
 * @property rings closed polygons as x/y pairs, the main landmass first.
 * @property seams per ring, true where an edge starts on a cut the map data makes (180° or the pole), not on a coast.
 * @property radial distance from the centre to the outermost coast of the main landmass, at [FingerprintGeometry.SAMPLES] angles.
 * @property approximate no bundled outline exists for the territory, so a plain ring stands in for it.
 */
internal class FingerprintOutline(
    val key: String,
    val rings: List<FloatArray>,
    val seams: List<BooleanArray>,
    val radial: FloatArray,
    val longitude: Double,
    val latitude: Double,
    val approximate: Boolean,
) {
    /** Middle and half size of the whole outline, for holding it up inside a frame. */
    val middleX: Float
    val middleY: Float
    val reach: Float

    init {
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        rings.forEach { r -> for (i in r.indices step 2) { x0 = min(x0, r[i]); x1 = max(x1, r[i]); y0 = min(y0, r[i + 1]); y1 = max(y1, r[i + 1]) } }
        middleX = (x0 + x1) / 2; middleY = (y0 + y1) / 2
        var far = 0f
        rings.forEach { r -> for (i in r.indices step 2) far = max(far, hypot(r[i] - middleX, r[i + 1] - middleY)) }
        reach = max(far, 1e-3f)
    }
}

internal object FingerprintGeometry {
    const val SAMPLES = 720
    private const val TAU = 2 * PI
    private const val TOLERANCE = 0.012
    private const val ANGLE_STEP = 0.02
    private const val LENGTH_STEP = 0.05
    /** Overseas parts are drawn no farther than this from the centre, in radii of the main landmass. */
    private const val REACH = 1.9

    fun angle(sample: Int): Double = (sample + 0.5) / SAMPLES * TAU - PI

    /** Value of a periodic angular profile at [theta], linearly interpolated. */
    fun at(profile: FloatArray, theta: Double): Float {
        val position = (theta + PI) / TAU * SAMPLES - 0.5
        val floor = kotlin.math.floor(position)
        val low = floor.toInt().mod(SAMPLES)
        val part = (position - floor).toFloat()
        return profile[low] + (profile[(low + 1) % SAMPLES] - profile[low]) * part
    }

    fun outline(key: String, source: List<WorldMapRing>): FingerprintOutline {
        val parts = source.map { Ring.of(it.coordinates) }.filter { it.x.size >= 3 }
        fun largest(of: List<Ring>) = of.maxByOrNull { abs(area(it.x, it.y)) * cos(radians(it.y.average())) }
        var main = largest(parts)
        var rings = parts
        if (main != null) {
            // Parts across the date line move next to the main landmass instead of to the far side of the world.
            val centre = main.x.average()
            rings = dissolve(parts.map { it.moved(360 * round((it.x.average() - centre) / 360), 0.0, 1.0) })
            main = largest(rings)
        }
        return (if (main == null) null else build(key, rings, main)) ?: placeholder(key)
    }

    /** A circle claims nothing about a coastline; the owner says in words that the outline is missing. */
    fun placeholder(key: String): FingerprintOutline {
        val count = 180
        val ring = FloatArray(count * 2) { val t = (it / 2).toDouble() / count * TAU; (if (it % 2 == 0) cos(t) else sin(t)).toFloat() }
        return FingerprintOutline(key, listOf(ring), listOf(BooleanArray(count)), FloatArray(SAMPLES) { 1f }, 0.0, 0.0, true)
    }

    private fun build(key: String, rings: List<Ring>, main: Ring): FingerprintOutline? {
        val (lon0, lat0) = centroid(main.x, main.y)
        val s0 = sin(radians(lat0))
        val c0 = cos(radians(lat0))
        val projected = rings.map { ring ->
            val x = DoubleArray(ring.x.size)
            val y = DoubleArray(ring.x.size)
            for (i in x.indices) {
                val l = radians(ring.x[i] - lon0)
                val p = radians(ring.y[i])
                val k = sqrt(2 / max(1e-6, 1 + s0 * sin(p) + c0 * cos(p) * cos(l)))
                x[i] = k * cos(p) * sin(l)
                y[i] = -k * (c0 * sin(p) - s0 * cos(p) * cos(l))
            }
            Ring(x, y, ring.seam)
        }
        val mainland = projected[rings.indexOf(main)]
        // Work at unit size, so tolerances mean the same for Russia and for Monaco.
        val size = sqrt(abs(area(mainland.x, mainland.y)) / PI)
        if (!size.isFinite() || size <= 0.0) return null
        val ordered = (listOf(mainland) + projected.filter { it !== mainland }.sortedByDescending { abs(area(it.x, it.y)) })
            .map { it.moved(0.0, 0.0, 1 / size).simplified(TOLERANCE) }
        val (cx, cy) = interiorCentre(ordered[0])
        val centred = ordered.map { it.moved(cx, cy, 1.0) }
        val rough = outermost(centred[0]) ?: return null
        var sum = 0.0
        rough.forEach { sum += ln(max(it.toDouble(), 1e-3)) }
        val mean = exp(sum / SAMPLES)
        val radial = FloatArray(SAMPLES) { (rough[it] / mean).toFloat() }
        val scaled = centred.map { it.moved(0.0, 0.0, 1 / mean) }
        val placed = mutableListOf(scaled[0])
        scaled.drop(1).sortedBy { hypot((it.x.min() + it.x.max()) / 2, (it.y.min() + it.y.max()) / 2) }
            .forEach { placed += it.within(radial, placed) }
        val nearby = placed.map { it.densified() }
        return FingerprintOutline(
            key,
            nearby.map { ring -> FloatArray(ring.x.size * 2) { (if (it % 2 == 0) ring.x[it / 2] else ring.y[it / 2]).toFloat() } },
            nearby.map { it.seam }, radial, lon0, lat0, false,
        )
    }

    /**
     * The bundled map stores some countries in pieces that share a border: Russia is cut along the Urals and again at the
     * date line. Such pieces become one landmass, so no inner border is ever drawn as if it were a coast.
     */
    private fun dissolve(rings: List<Ring>): List<Ring> {
        val result = rings.toMutableList()
        var a = 0
        while (a < result.size) {
            val joined = (a + 1 until result.size).firstNotNullOfOrNull { b -> join(result[a], result[b])?.let { b to it } }
            if (joined == null) a++ else { result.removeAt(joined.first); result[a] = joined.second }
        }
        return result
    }

    private fun join(a: Ring, b: Ring): Ring? {
        val span = min(min(a.span, b.span), 20.0)
        if (a.x.min() > b.x.max() + 0.01 || b.x.min() > a.x.max() + 0.01 || a.y.min() > b.y.max() + 0.01 || b.y.min() > a.y.max() + 0.01) return null
        val near = span * 0.01
        val ra = a.runAlong(b, near) ?: return null
        val rb = b.runAlong(a, near) ?: return null
        // Both pieces wind the same way, so they walk the shared border in opposite directions between the same two ends.
        // A coast can run beside the border for a few points more; the first pair that really coincides is the end.
        fun meet(ia: Int, stepA: Int, ib: Int, stepB: Int): Pair<Int, Int>? {
            for (sum in 0..6) for (i in 0..sum) {
                val p = (ia + i * stepA).mod(a.x.size); val q = (ib + (sum - i) * stepB).mod(b.x.size)
                if (hypot(a.x[p] - b.x[q], a.y[p] - b.y[q]) <= SAME_POINT) return p to q
            }
            return null
        }
        val (a0, b1) = meet(ra.first, 1, rb.second, -1) ?: return null
        val (a1, b0) = meet(ra.second, -1, rb.first, 1) ?: return null
        if (a0 == a1 || b0 == b1) return null
        val x = ArrayList<Double>(); val y = ArrayList<Double>(); val seam = ArrayList<Boolean>()
        fun walk(r: Ring, from: Int, to: Int) {
            var i = from
            while (i != to) { x += r.x[i]; y += r.y[i]; seam += r.seam[i]; i = (i + 1) % r.x.size }
        }
        walk(a, a1, a0)
        walk(b, b1, b0)
        return if (x.size < 3) null else Ring(x.toDoubleArray(), y.toDoubleArray(), seam.toBooleanArray())
    }

    private const val SAME_POINT = 0.02

    private class Ring(val x: DoubleArray, val y: DoubleArray, val seam: BooleanArray) {
        fun moved(cx: Double, cy: Double, scale: Double) =
            Ring(DoubleArray(x.size) { (x[it] - cx) * scale }, DoubleArray(y.size) { (y[it] - cy) * scale }, seam)

        val span: Double get() = max(x.max() - x.min(), y.max() - y.min())

        /** First and last vertex of the longest stretch that follows [other], or null when no edge does. */
        fun runAlong(other: Ring, near: Double): Pair<Int, Int>? {
            val n = x.size
            val on = BooleanArray(n) { i -> other.distance(x[i], y[i]) <= near }
            if (on.all { it }) return null
            val start = on.indexOfFirst { !it }
            var best: Pair<Int, Int>? = null
            var longest = 0.0
            var from = -1
            var length = 0.0
            for (k in 1..n) {
                val i = (start + k) % n
                if (on[i]) {
                    if (from < 0) { from = i; length = 0.0 } else length += hypot(x[i] - x[(i + n - 1) % n], y[i] - y[(i + n - 1) % n])
                } else {
                    val last = (i + n - 1) % n
                    if (from >= 0 && from != last && length > longest) { longest = length; best = from to last }
                    from = -1
                }
            }
            return best
        }

        private fun distance(px: Double, py: Double): Double {
            var best = Double.MAX_VALUE
            for (i in x.indices) {
                val j = (i + 1) % x.size
                val dx = x[j] - x[i]; val dy = y[j] - y[i]
                val l = dx * dx + dy * dy
                val t = if (l > 0) (((px - x[i]) * dx + (py - y[i]) * dy) / l).coerceIn(0.0, 1.0) else 0.0
                best = min(best, hypot(x[i] + dx * t - px, y[i] + dy * t - py))
            }
            return best
        }

        /**
         * Moves a remote part along its own bearing until it sits near the main landmass; shape and size stay true.
         * It stops before it would lie on [placed] parts, so an archipelago stays a set of separate islands.
         */
        fun within(radial: FloatArray, placed: List<Ring>): Ring {
            val mx = (x.min() + x.max()) / 2
            val my = (y.min() + y.max()) / 2
            val distance = hypot(mx, my)
            val reach = max(at(radial, atan2(my, mx)).toDouble() + 0.35, 1.0) * REACH / 1.35
            if (distance <= reach) return this
            var target = reach + 0.12 * ln(1 + distance - reach)
            var result = this
            while (true) {
                val pull = max(0.0, 1 - target / distance)
                result = Ring(DoubleArray(x.size) { x[it] - mx * pull }, DoubleArray(y.size) { y[it] - my * pull }, seam)
                if (pull == 0.0 || placed.none { it.touches(result) }) return result
                target += 0.12
            }
        }

        private fun touches(o: Ring): Boolean {
            val gap = 0.05
            return x.min() < o.x.max() + gap && o.x.min() < x.max() + gap && y.min() < o.y.max() + gap && o.y.min() < y.max() + gap
        }

        /** Closed Douglas–Peucker. The two anchors are the first point and the point farthest from it. */
        fun simplified(tolerance: Double): Ring {
            val n = x.size
            if (n < 8) return this
            val far = (0 until n).maxBy { hypot(x[it] - x[0], y[it] - y[0]) }
            if (far == 0) return this
            val keep = BooleanArray(n + 1)
            keep[0] = true; keep[far] = true; keep[n] = true
            for (i in 0 until n) if (seam[i] != seam[(i + n - 1) % n]) keep[i] = true
            val stack = ArrayDeque<IntArray>()
            var from = 0
            for (i in 1..n) if (keep[i]) { stack.addLast(intArrayOf(from, i)); from = i }
            while (stack.isNotEmpty()) {
                val (a, b) = stack.removeLast()
                if (b <= a + 1) continue
                val ax = x[a]; val ay = y[a]
                val dx = x[b % n] - ax; val dy = y[b % n] - ay
                val length = hypot(dx, dy)
                var worst = 0.0
                var at = -1
                for (i in a + 1 until b) {
                    val vx = x[i] - ax; val vy = y[i] - ay
                    val off = if (length > 1e-12) abs(dx * vy - dy * vx) / length else hypot(vx, vy)
                    if (off > worst) { worst = off; at = i }
                }
                if (at >= 0 && worst > tolerance) {
                    keep[at] = true
                    stack.addLast(intArrayOf(a, at)); stack.addLast(intArrayOf(at, b))
                }
            }
            val kept = (0 until n).filter { keep[it] }
            return if (kept.size < 3) this else
                Ring(DoubleArray(kept.size) { x[kept[it]] }, DoubleArray(kept.size) { y[kept[it]] }, BooleanArray(kept.size) { seam[kept[it]] })
        }

        /** Even steps in angle as well as length: a long straight border still has to bend around the rings below it. */
        fun densified(): Ring {
            val outX = ArrayList<Double>(x.size * 2)
            val outY = ArrayList<Double>(x.size * 2)
            val outSeam = ArrayList<Boolean>(x.size * 2)
            for (i in x.indices) {
                val j = (i + 1) % x.size
                val dx = x[j] - x[i]; val dy = y[j] - y[i]
                val turn = abs(wrap(atan2(y[j], x[j]) - atan2(y[i], x[i])))
                val steps = max(1.0, kotlin.math.ceil(max(hypot(dx, dy) / LENGTH_STEP, turn / ANGLE_STEP))).toInt().coerceAtMost(400)
                val length = hypot(dx, dy)
                val byAngle = turn / ANGLE_STEP > length / LENGTH_STEP && length > 1e-9
                // Foot of the perpendicular from the centre: a coast that passes close to it sweeps most of its angle there.
                val foot = if (byAngle) -(x[i] * dx + y[i] * dy) / length else 0.0
                val clearance = if (byAngle) abs(x[i] * dy - y[i] * dx) / length else 0.0
                val from = atan2(-foot, clearance)
                val until = atan2(length - foot, clearance)
                for (s in 0 until steps) {
                    val share = s.toDouble() / steps
                    val t = if (byAngle && s > 0) ((foot + clearance * tan(from + (until - from) * share)) / length).coerceIn(0.0, 1.0) else share
                    outX += x[i] + dx * t; outY += y[i] + dy * t; outSeam += seam[i]
                }
            }
            return Ring(outX.toDoubleArray(), outY.toDoubleArray(), outSeam.toBooleanArray())
        }

        companion object {
            fun of(coordinates: FloatArray): Ring {
                var n = coordinates.size / 2
                if (n > 1 && coordinates[0] == coordinates[2 * n - 2] && coordinates[1] == coordinates[2 * n - 1]) n--
                val x = DoubleArray(n) { coordinates[2 * it].toDouble() }
                val y = DoubleArray(n) { coordinates[2 * it + 1].toDouble() }
                fun cut(i: Int) = abs(x[i]) > 179.99 || y[i] < -89.9
                return Ring(x, y, BooleanArray(n) { cut(it) && cut((it + 1) % n) })
            }
        }
    }

    private fun radians(degrees: Double) = degrees * PI / 180

    fun wrap(angle: Double): Double = (angle + PI).mod(TAU) - PI

    private fun area(x: DoubleArray, y: DoubleArray): Double {
        var sum = 0.0
        for (i in x.indices) { val j = (i + 1) % x.size; sum += x[i] * y[j] - x[j] * y[i] }
        return sum / 2
    }

    private fun centroid(x: DoubleArray, y: DoubleArray): Pair<Double, Double> {
        // Relative to the first point: micro-states are far smaller than their coordinates.
        var a = 0.0; var cx = 0.0; var cy = 0.0
        for (i in x.indices) {
            val j = (i + 1) % x.size
            val xi = x[i] - x[0]; val yi = y[i] - y[0]; val xj = x[j] - x[0]; val yj = y[j] - y[0]
            val c = xi * yj - xj * yi
            a += c; cx += (xi + xj) * c; cy += (yi + yj) * c
        }
        return if (abs(a) < 1e-12) x.average() to y.average() else (x[0] + cx / (3 * a)) to (y[0] + cy / (3 * a))
    }

    private fun Ring.contains(px: Double, py: Double): Boolean {
        var inside = false
        var j = x.size - 1
        for (i in x.indices) {
            if ((y[i] > py) != (y[j] > py) && px < (x[j] - x[i]) * (py - y[i]) / (y[j] - y[i]) + x[i]) inside = !inside
            j = i
        }
        return inside
    }

    /** The centroid, or for crescents such as Croatia the roomiest interior point that stays close to it. */
    private fun interiorCentre(ring: Ring): Pair<Double, Double> {
        val (cx, cy) = centroid(ring.x, ring.y)
        if (ring.contains(cx, cy)) return cx to cy
        val x0 = ring.x.min(); val x1 = ring.x.max(); val y0 = ring.y.min(); val y1 = ring.y.max()
        var best = Double.NEGATIVE_INFINITY
        var result = cx to cy
        for (gy in 0..GRID) for (gx in 0..GRID) {
            val px = x0 + (x1 - x0) * gx / GRID; val py = y0 + (y1 - y0) * gy / GRID
            if (!ring.contains(px, py)) continue
            var edge = Double.MAX_VALUE
            for (i in ring.x.indices) edge = min(edge, hypot(ring.x[i] - px, ring.y[i] - py))
            val score = edge - 0.25 * hypot(px - cx, py - cy)
            if (score > best) { best = score; result = px to py }
        }
        return result
    }

    private const val GRID = 40

    private fun outermost(ring: Ring): DoubleArray? {
        val result = DoubleArray(SAMPLES)
        for (i in ring.x.indices) {
            val j = (i + 1) % ring.x.size
            val dx = ring.x[j] - ring.x[i]; val dy = ring.y[j] - ring.y[i]
            val turn = abs(wrap(atan2(ring.y[j], ring.x[j]) - atan2(ring.y[i], ring.x[i])))
            val steps = (turn / TAU * SAMPLES * 2).toInt() + 1
            for (s in 0..steps) {
                val px = ring.x[i] + dx * s / steps; val py = ring.y[i] + dy * s / steps
                val k = ((atan2(py, px) + PI) / TAU * SAMPLES).toInt().mod(SAMPLES)
                result[k] = max(result[k], hypot(px, py))
            }
        }
        val known = result.indices.filter { result[it] > 0 }
        if (known.isEmpty()) return null
        // Bridge unseen directions between their neighbours, around the circle.
        for (n in known.indices) {
            val a = known[n]
            val b = known[(n + 1) % known.size].let { if (it <= a) it + SAMPLES else it }
            for (k in a + 1 until b) result[k % SAMPLES] = result[a] + (result[b % SAMPLES] - result[a]) * (k - a) / (b - a)
        }
        return result
    }

    /** Screen direction of the great circle that leaves [from] for [to], north up. */
    fun bearing(from: FingerprintOutline, to: FingerprintOutline): Double {
        val l1 = radians(from.latitude); val l2 = radians(to.latitude)
        val d = radians(to.longitude - from.longitude)
        val b = atan2(sin(d) * cos(l2), cos(l1) * sin(l2) - sin(l1) * cos(l2) * cos(d))
        return atan2(-cos(b), sin(b))
    }

    /**
     * Gaussian blur of a periodic profile. [sigma] multiplies the harmonic number, so the kernel width in radians equals
     * [sigma]; done with a direct kernel because it stays short for every value used here.
     */
    fun smooth(profile: FloatArray, sigma: Double): FloatArray {
        val width = sigma / TAU * SAMPLES
        if (width < 0.15) return profile.copyOf()
        val reach = min(kotlin.math.ceil(width * 3.2).toInt(), SAMPLES / 2 - 1)
        val kernel = FloatArray(reach + 1) { exp(-0.5 * (it / width) * (it / width)).toFloat() }
        val total = kernel[0] + 2 * (1..reach).sumOf { kernel[it].toDouble() }.toFloat()
        return FloatArray(SAMPLES) { i ->
            var sum = profile[i] * kernel[0]
            for (k in 1..reach) {
                var a = i - k; if (a < 0) a += SAMPLES
                var b = i + k; if (b >= SAMPLES) b -= SAMPLES
                sum += (profile[a] + profile[b]) * kernel[k]
            }
            sum / total
        }
    }
}
