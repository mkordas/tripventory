package io.tripventory.compose.motion.export

import java.nio.ByteBuffer

/** Flexible YUV may have padded rows and interleaved chroma with distinct starting offsets. */
internal class MotionPlane(private val buffer: ByteBuffer, private val rowStride: Int, private val pixelStride: Int) {
    private val start = buffer.position()
    fun put(x: Int, y: Int, value: Int) {
        buffer.put(start + y * rowStride + x * pixelStride, value.toByte())
    }
}

/** BT.709 limited range. Two reusable ARGB rows avoid a second full-size 4K bitmap. */
internal class MotionYuv420(private val width: Int) {
    val rows = IntArray(width * 2)

    fun writePair(row: Int, y: MotionPlane, u: MotionPlane, v: MotionPlane) {
        for (x in 0 until width step 2) {
            var red = 0
            var green = 0
            var blue = 0
            for (dy in 0..1) for (dx in 0..1) {
                val pixel = rows[dy * width + x + dx]
                val r = pixel ushr 16 and 255
                val g = pixel ushr 8 and 255
                val b = pixel and 255
                y.put(x + dx, row + dy, 16 + ((11966 * r + 40254 * g + 4064 * b + 32768) shr 16))
                red += r
                green += g
                blue += b
            }
            u.put(x / 2, row / 2, 128 + ((-6596 * red - 22189 * green + 28785 * blue + 131072) shr 18))
            v.put(x / 2, row / 2, 128 + ((28785 * red - 26145 * green - 2640 * blue + 131072) shr 18))
        }
    }
}

internal fun motionPtsUs(frame: Int, fps: Int = 60): Long = frame * 1_000_000L / fps
