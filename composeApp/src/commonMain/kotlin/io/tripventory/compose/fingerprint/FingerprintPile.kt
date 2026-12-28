package io.tripventory.compose.fingerprint

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * The third view: the true outlines on top of each other, north up and never bent, only enlarged as a whole. The first
 * country is the innermost. Each later one is a little larger, so it changes none of the others.
 */
internal class FingerprintPile(private val layout: FingerprintLayout) {
    private val extents = FloatArray(layout.size)
    private val detail = arrayOfNulls<Array<Array<IntArray>>>(layout.size)

    init {
        var widest = 0f
        layout.layers.forEachIndexed { i, layer ->
            val o = layer.outline
            var far = 0f
            o.rings.forEach { r -> for (k in r.indices step 2) far = max(far, hypot(r[k] - o.middleX, r[k + 1] - o.middleY)) }
            widest = max(widest, far / o.reach * size(i))
            extents[i] = widest
        }
    }

    /** What fits the first countries into the unit circle; [count] may be a fraction. */
    fun extent(count: Float): Float {
        if (extents.isEmpty()) return 1f
        val at = (count - 1f).coerceIn(0f, extents.lastIndex.toFloat())
        val low = at.toInt()
        return mix(extents[low], extents[min(low + 1, extents.lastIndex)], at - low)
    }

    /** Enlargement of the unchanged outline of a country, in extents. */
    fun scale(layer: Int, extent: Float): Float = size(layer) / layout.layers[layer].outline.reach / extent

    /** Seen from the side the first country lies highest. */
    fun height(layer: Int, extent: Float): Float = HEIGHT * (0.6f - size(layer) / extent)

    /** Vertex indices for each contour, straying at most [error] extents from the true outline. */
    fun lines(layer: Int, extent: Float, error: Float): Array<IntArray> = lines(layer, error * extent / size(layer))

    /** The same, with [error] as a share of the half size of the outline. */
    fun lines(layer: Int, error: Float): Array<IntArray> {
        val levels = detail[layer] ?: layout.layers[layer].let { l ->
            Array(TOLERANCES.size) { level -> Array(l.contours.size) { FingerprintLayout.simplify(layout.shape, l.contours[it], TOLERANCES[level] * l.outline.reach) } }
        }.also { detail[layer] = it }
        return levels[TOLERANCES.indexOfLast { it <= error }.coerceAtLeast(0)]
    }

    private companion object {
        const val HEIGHT = 0.6f
        /** Shares of the half size of an outline. */
        val TOLERANCES = floatArrayOf(0.0004f, 0.0015f, 0.004f, 0.01f)

        fun size(layer: Int): Float = 1f + 0.5f * layer.toFloat().pow(0.6f)
    }
}
