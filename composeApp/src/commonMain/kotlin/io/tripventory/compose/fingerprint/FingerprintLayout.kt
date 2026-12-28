package io.tripventory.compose.fingerprint

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/** Points of one closed contour: [first] until [last] in the vertex arrays of the layout. */
internal class FingerprintContour(val first: Int, val last: Int, val inArtwork: Boolean) {
    val size: Int get() = last - first
}

/** @property rim distance of the ring from the origin at [RIM_SAMPLES] even angles, for the wall between two rings. */
internal class FingerprintLayer(
    val outline: FingerprintOutline, val radius: Float, val contours: List<FingerprintContour>, val rim: FloatArray,
) {
    /** Vertex indices per level of detail, one array per contour that the artwork shows. */
    lateinit var detail: Array<Array<IntArray>>

    companion object { const val RIM_SAMPLES = 120 }
}

/** What fits the first n layers into the unit circle. */
internal class FingerprintFrame(val centreX: Float, val centreY: Float, val extent: Float, val openness: Float)

/**
 * The one geometry behind the fingerprint, the sculpture, every film and every exported picture.
 *
 * Countries are laid around each other in the order given, like growth rings. A ring starts from the relief of the
 * rings below it, softened a little, and adds the relief of its own outline and a gentle lean towards where that country
 * lies from the previous one. It depends only on earlier countries, so a new one adds a ring and changes none.
 *
 * @property art x/y pairs in ring units; the first country's centre is the origin.
 * @property shape x/y pairs of the true outline of the same vertices, with a mean radius of one.
 */
internal class FingerprintLayout private constructor(
    val layers: List<FingerprintLayer>,
    val art: FloatArray,
    val shape: FloatArray,
    /** Bit 1: hidden in the artwork. Bit 2: hidden in the true outline (a map cut, not a coast). */
    val hidden: ByteArray,
    /** frames[n] belongs to the first n layers; frames[0] repeats frames[1]. */
    val frames: List<FingerprintFrame>,
) {
    val size: Int get() = layers.size

    /** Frame for a fractional number of layers, so growth never jumps. */
    fun frame(count: Float): FingerprintFrame {
        if (layers.isEmpty()) return FingerprintFrame(0f, 0f, 1f, 1f)
        val clamped = count.coerceIn(0f, size.toFloat())
        val low = clamped.toInt()
        val a = frames[low]
        val b = frames[min(low + 1, size)]
        // True outlines differ a lot in size, so the picture makes room before the next one is drawn into it.
        val t = (clamped - low).let { if (low < 6) 1f - (1f - it) * (1f - it) * (1f - it) else it }
        return FingerprintFrame(a.centreX + (b.centreX - a.centreX) * t, a.centreY + (b.centreY - a.centreY) * t,
            a.extent + (b.extent - a.extent) * t, a.openness + (b.openness - a.openness) * t)
    }

    companion object {
        /** Ring-unit tolerances of the detail levels. */
        val TOLERANCES = floatArrayOf(0.02f, 0.07f, 0.2f, 0.6f)

        private const val FIRST_RADIUS = 2.6
        private const val RELIEF = 1.9
        private const val RELIEF_GROWTH = 0.045
        private const val CARRY = 0.92
        private const val SOFTEN = 1.6
        private const val GAP = 0.42
        private const val LEAN = 1.0
        private const val KNEE = 0.3
        private const val BLUR = 0.012
        private const val COAST = 0.3
        private const val LONGEST_ISLAND = 2.4
        /** True outlines of small collections are drawn at this share of the ring they would become. */
        const val OPEN_SCALE = 0.86f

        /**
         * With one to five countries the piece is made of real, readable outlines. They gradually close into rings:
         * beyond that, overlapping coastlines would only be a tangle.
         */
        private fun openness(count: Int): Float = when (count) { 0, 1 -> 1f; 2 -> 0.8f; 3 -> 0.45f; 4 -> 0.2f; 5 -> 0.06f; else -> 0f }

        fun of(outlines: List<FingerprintOutline>): FingerprintLayout {
            val samples = FingerprintGeometry.SAMPLES
            val total = outlines.sumOf { o -> o.rings.sumOf { it.size / 2 } }
            val art = FloatArray(total * 2)
            val shape = FloatArray(total * 2)
            val hidden = ByteArray(total)
            val cosine = DoubleArray(samples) { cos(FingerprintGeometry.angle(it)) }
            val sine = DoubleArray(samples) { sin(FingerprintGeometry.angle(it)) }
            var ring: FloatArray? = null
            var next = 0
            val layers = outlines.mapIndexed { index, outline ->
                val log = FloatArray(samples) { ln(max(outline.radial[it], 0.02f)) }
                val soft = FingerprintGeometry.smooth(log, BLUR)
                val relief = FloatArray(samples) { tanh(soft[it] / 0.55f) }
                val level = relief.average()
                val finer = FingerprintGeometry.smooth(log, 0.0035)
                val below = ring
                val radius: Double
                val current: FloatArray
                if (below == null) {
                    radius = FIRST_RADIUS
                    current = FloatArray(samples) { (radius * (1 + 0.42 * (relief[it] - level))).toFloat() }
                } else {
                    val gap = 1 + 1.6 * exp(-index / 10.0)
                    val base = FingerprintGeometry.smooth(below, SOFTEN / below.average())
                    val mean = base.average()
                    radius = mean + gap
                    val lean = FingerprintGeometry.bearing(outlines[index - 1], outline)
                    val lc = cos(lean) * LEAN
                    val ls = sin(lean) * LEAN
                    val amount = (RELIEF + RELIEF_GROWTH * radius) * (0.5 + 0.5 * gap)
                    val floor = GAP * sqrt(gap)
                    current = FloatArray(samples) {
                        val wanted = radius + (base[it] - mean) * CARRY + amount * (relief[it] - level) + cosine[it] * lc + sine[it] * ls
                        val least = max(base[it].toDouble(), below[it] - 0.1) + floor
                        // Smooth maximum: a ring rests on the one below it and never crosses it.
                        val high = max(wanted, least)
                        (high + KNEE * ln(1 + exp(-abs(wanted - least) / KNEE))).toFloat()
                    }
                }
                val drawn = FloatArray(samples) { (current[it] + COAST * tanh((finer[it] - soft[it]) * 4.0)).toFloat() }
                val clear = current.copyOf()
                var shifted = false
                val contours = outline.rings.mapIndexed { r, points ->
                    val n = points.size / 2
                    val first = next
                    next += n
                    var artwork = true
                    var base = 0f
                    if (r > 0) {
                        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                        var turn = 0.0; var low = 0.0; var high = 0.0
                        base = Float.MAX_VALUE
                        for (i in 0 until n) {
                            val x = points[2 * i]; val y = points[2 * i + 1]
                            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                            val theta = atan2(y.toDouble(), x.toDouble())
                            base = min(base, hypot(x, y) - FingerprintGeometry.at(outline.radial, theta))
                            if (i > 0) {
                                turn += FingerprintGeometry.wrap(theta - atan2(points[2 * i - 1].toDouble(), points[2 * i - 2].toDouble()))
                                low = min(low, turn); high = max(high, turn)
                            }
                        }
                        // Specks would only be dust between the rings, and a long part has no room there except as a
                        // sliver beside its own ring. The true outline always has all of them.
                        artwork = max(x1 - x0, y1 - y0) * radius >= 0.6 && (high - low) * (1 + base) * radius <= LONGEST_ISLAND
                    }
                    for (i in 0 until n) {
                        val x = points[2 * i]; val y = points[2 * i + 1]
                        val theta = atan2(y.toDouble(), x.toDouble())
                        val distance = hypot(x, y)
                        val coast = FingerprintGeometry.at(outline.radial, theta)
                        val edge = FingerprintGeometry.at(drawn, theta)
                        val rho = if (r == 0) edge - 0.4f * tanh((coast - distance) * 2)
                            else edge + 0.35f + 0.8f * tanh((distance - coast - base) * radius.toFloat() / 1.2f)
                        val v = first + i
                        art[2 * v] = (rho * cos(theta)).toFloat()
                        art[2 * v + 1] = (rho * sin(theta)).toFloat()
                        shape[2 * v] = x
                        shape[2 * v + 1] = y
                        hidden[v] = ((if (artwork) 0 else 1) or (if (outline.seams[r][i]) 2 else 0)).toByte()
                        if (r > 0 && artwork) {
                            val k = ((theta + kotlin.math.PI) / (2 * kotlin.math.PI) * samples).toInt().mod(samples)
                            if (rho > clear[k]) { clear[k] = rho; shifted = true }
                        }
                    }
                    FingerprintContour(first, next, artwork)
                }
                if (shifted) {
                    val cleared = FingerprintGeometry.smooth(clear, 0.012)
                    for (i in current.indices) current[i] = max(current[i], cleared[i])
                }
                ring = current
                FingerprintLayer(outline, radius.toFloat(), contours, FloatArray(FingerprintLayer.RIM_SAMPLES) { drawn[it * samples / FingerprintLayer.RIM_SAMPLES] })
            }
            layers.forEach { layer ->
                layer.detail = Array(TOLERANCES.size) { level ->
                    Array(layer.contours.size) { simplify(art, layer.contours[it], TOLERANCES[level]) }
                }
            }
            return FingerprintLayout(layers, art, shape, hidden, frames(layers, art, shape, hidden))
        }

        private fun frames(layers: List<FingerprintLayer>, art: FloatArray, shape: FloatArray, hidden: ByteArray): List<FingerprintFrame> {
            if (layers.isEmpty()) return emptyList()
            val result = ArrayList<FingerprintFrame>(layers.size + 1)
            for (count in 1..layers.size) {
                val open = openness(count)
                // Once rings are closed, only the outer ones can touch the edge.
                val from = if (open > 0f || count < 9) 0 else count - 3
                var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                fun each(use: (Float, Float) -> Unit) {
                    for (l in from until count) {
                        val scale = layers[l].radius * OPEN_SCALE
                        layers[l].contours.forEach { c ->
                            for (v in c.first until c.last) {
                                if (open == 0f && hidden[v].toInt() and 1 != 0) continue
                                use(art[2 * v] + (shape[2 * v] * scale - art[2 * v]) * open,
                                    art[2 * v + 1] + (shape[2 * v + 1] * scale - art[2 * v + 1]) * open)
                            }
                        }
                    }
                }
                each { x, y -> x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
                val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
                var extent = 0f
                each { x, y -> extent = max(extent, hypot(x - cx, y - cy)) }
                result += FingerprintFrame(cx, cy, max(extent, 1e-3f), open)
            }
            return listOf(result.first()) + result
        }

        internal fun simplify(art: FloatArray, contour: FingerprintContour, tolerance: Float): IntArray {
            val n = contour.size
            if (n < 8) return IntArray(n) { contour.first + it }
            val keep = BooleanArray(n + 1)
            fun x(i: Int) = art[2 * (contour.first + i % n)]
            fun y(i: Int) = art[2 * (contour.first + i % n) + 1]
            // Three anchors keep a round contour round at any tolerance.
            val stack = ArrayDeque<Int>()
            for (k in 0 until 3) { keep[n * k / 3] = true; stack.addLast(n * k / 3); stack.addLast(n * (k + 1) / 3) }
            while (stack.isNotEmpty()) {
                val b = stack.removeLast(); val a = stack.removeLast()
                if (b <= a + 1) continue
                val ax = x(a); val ay = y(a); val dx = x(b) - ax; val dy = y(b) - ay
                val length = hypot(dx, dy)
                var worst = 0f
                var at = -1
                for (i in a + 1 until b) {
                    val vx = x(i) - ax; val vy = y(i) - ay
                    val off = if (length > 1e-6f) abs(dx * vy - dy * vx) / length else hypot(vx, vy)
                    if (off > worst) { worst = off; at = i }
                }
                if (at >= 0 && worst > tolerance) {
                    keep[at] = true
                    stack.addLast(a); stack.addLast(at); stack.addLast(at); stack.addLast(b)
                }
            }
            var count = 0
            for (i in 0 until n) if (keep[i]) count++
            val result = IntArray(count)
            var k = 0
            for (i in 0 until n) if (keep[i]) result[k++] = contour.first + i
            return result
        }
    }
}

/** Height of a ring in the sculpture, in extents: the first country is the foot of the vessel, the newest its rim. */
internal fun fingerprintHeight(radius: Float, extent: Float): Float {
    val share = (radius / extent).coerceIn(0f, 1.2f)
    return share.pow(1.7f) * 1.05f - 0.44f
}
