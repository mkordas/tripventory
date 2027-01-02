package io.tripventory.compose.timelinefilm

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Draws one small solid model with a depth for every point. Triangles sorted by their middle would tear long flat parts:
 * a roof or a window then lies over what stands before it, and a car looks bent. Two by two points make one pixel of the [picture].
 */
internal class TimelineRaster(private val side: Int) {
    val size = side * 2
    private val depth = FloatArray(size * size)
    private val paint = IntArray(size * size)
    private val out = IntArray(side * side)

    fun clear() { depth.fill(Float.NEGATIVE_INFINITY); paint.fill(0) }

    /** Whatever turns its back is left out. A greater depth is nearer. */
    fun triangle(xs: FloatArray, ys: FloatArray, zs: FloatArray, rgb: FloatArray, a: Int, b: Int, c: Int) {
        val ax = xs[a]; val ay = ys[a]; val bx = xs[b]; val by = ys[b]; val cx = xs[c]; val cy = ys[c]
        val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
        if (area >= 0f) return
        val top = max(0, ceil(min(ay, min(by, cy)) - .5f).toInt()); val bottom = min(size - 1, floor(max(ay, max(by, cy)) - .5f).toInt())
        val left = max(0, ceil(min(ax, min(bx, cx)) - .5f).toInt()); val right = min(size - 1, floor(max(ax, max(bx, cx)) - .5f).toInt())
        for (y in top..bottom) for (x in left..right) {
            val px = x + .5f; val py = y + .5f
            val u = ((bx - px) * (cy - py) - (cx - px) * (by - py)) / area
            val v = ((cx - px) * (ay - py) - (ax - px) * (cy - py)) / area
            val w = 1 - u - v
            if (u < -EDGE || v < -EDGE || w < -EDGE) continue
            val z = u * zs[a] + v * zs[b] + w * zs[c]; val i = y * size + x
            if (z <= depth[i]) continue
            depth[i] = z
            fun part(k: Int) = ((u * rgb[a * 3 + k] + v * rgb[b * 3 + k] + w * rgb[c * 3 + k]) * 255 + .5f).toInt().coerceIn(0, 255)
            paint[i] = 255 shl 24 or (part(0) shl 16) or (part(1) shl 8) or part(2)
        }
    }

    /** ARGB with straight alpha, which softens the edges. */
    fun picture(): IntArray {
        for (y in 0 until side) for (x in 0 until side) {
            val i = y * 2 * size + x * 2; var seen = 0; var r = 0; var g = 0; var b = 0
            for (k in 0..3) { val c = paint[i + (k and 1) + (k shr 1) * size]; if (c != 0) { seen++; r += c shr 16 and 255; g += c shr 8 and 255; b += c and 255 } }
            out[y * side + x] = if (seen == 0) 0 else (255 * seen / 4 shl 24) or (r / seen shl 16) or (g / seen shl 8) or b / seen
        }
        return out
    }

    private companion object { const val EDGE = 1e-4f }
}

/** Puts ARGB pixels with straight alpha in place of everything the picture held. */
internal expect fun ImageBitmap.replacePixels(argb: IntArray)

/** The same pixels as Skia keeps them: blue first, multiplied by their alpha. */
internal fun premultiplied(argb: IntArray) = ByteArray(argb.size * 4).also { out ->
    for (i in argb.indices) {
        val c = argb[i]; val a = c ushr 24
        if (a == 0) continue
        out[i * 4] = ((c and 255) * a / 255).toByte(); out[i * 4 + 1] = ((c shr 8 and 255) * a / 255).toByte()
        out[i * 4 + 2] = ((c shr 16 and 255) * a / 255).toByte(); out[i * 4 + 3] = a.toByte()
    }
}
