package io.tripventory.compose.motion.host

import io.tripventory.compose.globe.GlobeView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * The blur of a camera with an open shutter, worked out from one sharp picture of the globe: every pixel is averaged along the way
 * its piece of ground travels while the shutter is open. Drawing the globe many times per frame would give almost the same picture
 * for many times the work. Light is averaged linearly, as on a sensor, so bright routes keep their strength.
 */
internal class CameraMotionBlur(private val width: Int, private val height: Int) {
    private val cell = maxOf(4, width / 68)
    private val columns = width / cell + 2
    private val rows = height / cell + 2
    private val dx = FloatArray(columns * rows)
    private val dy = FloatArray(columns * rows)
    private var light: LongArray? = null

    /** [open] and [close] are the camera at both ends of the exposure, [middle] the one that drew [rgba]. Returns a new picture. */
    fun apply(rgba: ByteArray, open: GlobeView, middle: GlobeView, close: GlobeView): ByteArray {
        var longest = 0f
        for (j in 0 until rows) for (i in 0 until columns) {
            val k = j * columns + i
            travel(i * cell + 0.5, j * cell + 0.5, open, middle, close, k)
            longest = maxOf(longest, abs(dx[k]), abs(dy[k]))
        }
        if (longest < STILL) return rgba
        val source = light ?: LongArray(width * height).also { light = it }
        for (i in source.indices) {
            val at = i * 4
            source[i] = RED[rgba[at].toInt() and 255] or GREEN[rgba[at + 1].toInt() and 255] or BLUE[rgba[at + 2].toInt() and 255]
        }
        val out = ByteArray(rgba.size)
        val lastX = (width - 1) * STEPS - 1
        val lastY = (height - 1) * STEPS - 1
        for (y in 0 until height) {
            val row = y / cell * columns
            val fy = (y % cell).toFloat() / cell
            for (x in 0 until width) {
                val k = row + x / cell
                val fx = (x % cell).toFloat() / cell
                val vx = blend(dx, k, fx, fy)
                val vy = blend(dy, k, fx, fy)
                val length = maxOf(abs(vx), abs(vy))
                val at = (y * width + x) * 4
                if (length < STILL) { rgba.copyInto(out, at, at, at + 4); continue }
                // Each sample already covers two pixels in each direction.
                val taps = (length * 0.6f).toInt().coerceAtMost(MAX_TAPS - 2) + 2
                var sum = 0L
                for (tap in 0 until taps) {
                    val t = (tap + 0.5f) / taps - 0.5f
                    val px = ((x + vx * t) * STEPS + 0.5f).toInt().coerceIn(0, lastX)
                    val py = ((y + vy * t) * STEPS + 0.5f).toInt().coerceIn(0, lastY)
                    val i = py / STEPS * width + px / STEPS
                    val wx = px % STEPS
                    val wy = py % STEPS
                    sum += (source[i] * (STEPS - wx) + source[i + 1] * wx) * (STEPS - wy) + (source[i + width] * (STEPS - wx) + source[i + width + 1] * wx) * wy
                }
                val share = taps * STEPS * STEPS
                out[at] = DISPLAY[(sum and MASK).toInt() / share]
                out[at + 1] = DISPLAY[(sum shr BITS and MASK).toInt() / share]
                out[at + 2] = DISPLAY[(sum shr 2 * BITS and MASK).toInt() / share]
                out[at + 3] = -1
            }
        }
        return out
    }

    private fun blend(field: FloatArray, k: Int, fx: Float, fy: Float): Float {
        val top = field[k] + (field[k + 1] - field[k]) * fx
        val bottom = field[k + columns] + (field[k + columns + 1] - field[k + columns]) * fx
        return top + (bottom - top) * fy
    }

    /** Beside the globe the nearest ground at the limb decides, so the movement has no edge there. It fades with the air: the sky and the words in it stand still. */
    private fun travel(x: Double, y: Double, open: GlobeView, middle: GlobeView, close: GlobeView, k: Int) {
        val ray = (middle.look * middle.focalPx + middle.right * (x - middle.opticalCenter.x) - middle.up * (y - middle.opticalCenter.y)).normalized()
        val b = middle.eye dot ray
        val inside = b * b - middle.distanceSquaredMinusOne
        val ground = (middle.eye + ray * (-b - if (inside > 0) sqrt(inside) else 0.0)).normalized()
        val from = open.project(ground)
        val to = close.project(ground)
        val still = b >= 0 || from == null || to == null
        val above = if (inside >= 0) 0.0 else (sqrt((middle.eye dot middle.eye) - b * b) - 1) * middle.focalPx / -b
        val air = (1 - above / (AIR_SHARE * width)).coerceIn(0.0, 1.0).toFloat()
        dx[k] = if (still) 0f else (to!!.x - from!!.x) * air
        dy[k] = if (still) 0f else (to!!.y - from!!.y) * air
        val length = hypot(dx[k], dy[k])
        // A fast zoom may cross a large part of the picture near its edges; beyond this the samples would show as copies.
        val limit = MAX_SHARE * width
        if (length > limit) { dx[k] *= limit / length; dy[k] *= limit / length }
    }

    private companion object {
        const val STILL = 0.35f
        const val MAX_TAPS = 32
        /** Sample positions per pixel; quarters keep slow movements free of visible steps. */
        const val STEPS = 4
        /** Three colours share one number: 12 bits of light, 4 of weight and 5 for the sum of the samples each. */
        const val BITS = 21
        const val MASK = (1L shl BITS) - 1
        const val MAX_SHARE = 0.045f
        /** Height of the moving air above the limb, as a part of the width of the picture. */
        const val AIR_SHARE = 0.07
        const val LEVELS = 4096
        val RED = LongArray(256) { ((it / 255.0).let { c -> if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4) } * (LEVELS - 1)).roundToLong() }
        val GREEN = LongArray(256) { RED[it] shl BITS }
        val BLUE = LongArray(256) { RED[it] shl 2 * BITS }
        val DISPLAY = ByteArray(LEVELS) {
            val c = it / (LEVELS - 1.0)
            ((if (c <= 0.0031308) c * 12.92 else 1.055 * c.pow(1 / 2.4) - 0.055) * 255).roundToInt().toByte()
        }
    }
}
