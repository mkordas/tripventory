package io.tripventory.compose.fingerprint

import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Points of one closed contour: [first] until [last] in the vertex arrays of the layout. */
internal class FingerprintContour(val first: Int, val last: Int) {
    val size: Int get() = last - first
}

internal class FingerprintLayer(val outline: FingerprintOutline, val contours: List<FingerprintContour>) {
    /** Vertex indices for each level of detail and contour. */
    lateinit var detail: Array<Array<IntArray>>
}

/**
 * The one geometry behind every screen, film and exported picture: the true outlines of the countries on top of each
 * other in the order given. No outline is ever bent, only enlarged as a whole; the first country is the smallest and
 * highest. A size depends only on the place in the order, so a new last country changes no other.
 */
internal class FingerprintLayout private constructor(
    val layers: List<FingerprintLayer>,
    /** x/y pairs around the middle of each outline, which reaches one unit from it. */
    val shape: FloatArray,
    /** True where the edge that starts here is a cut of the map, not a coast. */
    val seam: BooleanArray,
) {
    val size: Int get() = layers.size

    /** What fits the first countries into the unit circle; [count] may be a fraction, so growth never jumps. */
    fun extent(count: Float): Float = size(max(0f, min(count, size.toFloat()) - 1f))

    /** The outlines of one layer, straying at most [error] of its size from the truth. */
    fun lines(layer: Int, error: Float): Array<IntArray> =
        layers[layer].detail[TOLERANCES.indexOfLast { it <= error }.coerceAtLeast(0)]

    companion object {
        /** Shares of the half size of an outline. */
        private val TOLERANCES = floatArrayOf(0f, 0.0005f, 0.0015f, 0.004f, 0.01f)

        /** Half size of the outline at a place in the order. The first ones grow fast enough to be told apart. */
        fun size(place: Float): Float = 1f + 0.5f * place.pow(0.6f)

        /** Seen from the side every country has its own storey, the first one on top. */
        fun height(place: Float, count: Float): Float =
            if (count <= 1f) 0f else min(1.15f, 0.22f * (count - 1f)) * (0.5f - (place / (count - 1f)).coerceIn(0f, 1f))

        fun of(outlines: List<FingerprintOutline>): FingerprintLayout {
            val total = outlines.sumOf { o -> o.rings.sumOf { it.size / 2 } }
            val shape = FloatArray(total * 2)
            val seam = BooleanArray(total)
            var next = 0
            val layers = outlines.map { outline ->
                FingerprintLayer(outline, outline.rings.mapIndexed { r, points ->
                    val first = next
                    for (i in 0 until points.size / 2) {
                        shape[2 * next] = (points[2 * i] - outline.middleX) / outline.reach
                        shape[2 * next + 1] = (points[2 * i + 1] - outline.middleY) / outline.reach
                        seam[next++] = outline.seams[r][i]
                    }
                    FingerprintContour(first, next)
                })
            }
            layers.forEach { layer ->
                layer.detail = Array(TOLERANCES.size) { level -> Array(layer.contours.size) { simplify(shape, seam, layer.contours[it], TOLERANCES[level]) } }
            }
            return FingerprintLayout(layers, shape, seam)
        }

        private fun simplify(shape: FloatArray, seam: BooleanArray, contour: FingerprintContour, tolerance: Float): IntArray {
            val n = contour.size
            if (n < 8 || tolerance <= 0f) return IntArray(n) { contour.first + it }
            val keep = BooleanArray(n + 1)
            fun x(i: Int) = shape[2 * (contour.first + i % n)]
            fun y(i: Int) = shape[2 * (contour.first + i % n) + 1]
            // Three anchors keep a round contour round at any tolerance; the ends of a cut stay where they are.
            for (k in 0..3) keep[n * k / 3] = true
            for (i in 0 until n) if (seam[contour.first + i] != seam[contour.first + (i + n - 1) % n]) keep[i] = true
            val stack = ArrayDeque<Int>()
            var from = 0
            for (i in 1..n) if (keep[i]) { stack.addLast(from); stack.addLast(i); from = i }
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
            return (0 until n).filter { keep[it] }.map { contour.first + it }.toIntArray()
        }
    }
}
