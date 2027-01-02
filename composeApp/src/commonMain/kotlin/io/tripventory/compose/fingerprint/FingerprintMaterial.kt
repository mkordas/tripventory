package io.tripventory.compose.fingerprint

import androidx.compose.ui.graphics.Color

/**
 * A metal described by its response to light, dark to bright. [ambient] and [gloss] shape the anisotropic highlight of a
 * drawn wire: it is brightest where the wire runs across the light.
 */
internal class FingerprintMaterial private constructor(
    val id: String,
    private val stops: Array<IntArray>,
    private val positions: FloatArray,
    val ambient: Float,
    val gloss: Float,
) {
    private val ramp = IntArray(SIZE) { index ->
        val t = index / (SIZE - 1f)
        val k = (1 until positions.size).firstOrNull { t <= positions[it] } ?: positions.lastIndex
        val u = ((t - positions[k - 1]) / (positions[k] - positions[k - 1])).coerceIn(0f, 1f)
        val a = stops[k - 1]; val b = stops[k]
        (0..2).fold(0) { packed, c -> (packed shl 8) or mix(a[c].toFloat(), b[c].toFloat(), u).toInt().coerceIn(0, 255) }
    }

    /** Opaque RGB for a tone from 0 to 1. */
    fun rgb(tone: Float): Int = ramp[(tone * (SIZE - 1)).toInt().coerceIn(0, SIZE - 1)]

    fun colour(tone: Float): Color = Color(0xFF000000.toInt() or rgb(tone))

    companion object {
        private const val SIZE = 256
        private val METAL = floatArrayOf(0f, 0.35f, 0.62f, 0.84f, 1f)

        /** Desaturated champagne: warm in the shadows, almost white in the light. The default everywhere. */
        val CHAMPAGNE = FingerprintMaterial("champagne", arrayOf(intArrayOf(50, 40, 32), intArrayOf(124, 99, 69),
            intArrayOf(194, 165, 121), intArrayOf(232, 212, 175), intArrayOf(255, 248, 231)), METAL, 0.30f, 0.70f)

        val SILVER = FingerprintMaterial("silver", arrayOf(intArrayOf(36, 43, 54), intArrayOf(88, 99, 116),
            intArrayOf(152, 163, 180), intArrayOf(210, 218, 230), intArrayOf(250, 252, 255)), METAL, 0.30f, 0.70f)

        /** One ink without light and shade, for print, engraving and transparent backgrounds. */
        val WHITE_INK = ink("white", 255)
        val BLACK_INK = ink("black", 16)

        private fun ink(id: String, level: Int) =
            FingerprintMaterial(id, arrayOf(IntArray(3) { level }, IntArray(3) { level }), floatArrayOf(0f, 1f), 1f, 0f)
    }
}
