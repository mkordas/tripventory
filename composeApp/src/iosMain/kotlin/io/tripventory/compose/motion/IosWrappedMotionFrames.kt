package io.tripventory.compose.motion

import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.motion.iosencoder.WrappedMotionProbe
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.plus
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.Foundation.NSMutableData
import platform.posix.memcpy

/** Narrow, synchronous Swift bridge. The caller owns the locked pixel buffer for this call only. */
class IosWrappedMotionFrames private constructor(private val source: WrappedMotionProbe) {
    val width = source.profile.width
    val height = source.profile.height
    val fps = source.profile.fps
    val frames = source.frames

    // Delay the only surface allocation until the encoder actually accepts input.
    private val surface by lazy { ImageBitmap(width, height) }
    private val stripe by lazy { IntArray(width * STRIPE_ROWS) }

    @OptIn(ExperimentalForeignApi::class)
    fun render(index: Int, destination: NSMutableData, bytesPerRow: Int): Boolean {
        if (index !in 0 until frames || bytesPerRow < width * 4 ||
            destination.length < bytesPerRow.toULong() * height.toULong()
        ) return false
        val base = destination.mutableBytes?.reinterpret<ByteVar>() ?: return false
        return try {
            source.render(index, surface)
            // Compose returns opaque sRGB ARGB ints. On iOS little endian these are BGRA bytes.
            stripe.usePinned { pixels ->
                for (y in 0 until height step STRIPE_ROWS) {
                    val rows = minOf(STRIPE_ROWS, height - y)
                    surface.readPixels(stripe, 0, y, width, rows)
                    for (row in 0 until rows) {
                        memcpy(base + (y + row).toLong() * bytesPerRow, pixels.addressOf(row * width), width.toULong() * 4uL)
                    }
                }
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    companion object {
        private const val STRIPE_ROWS = 64

        fun fixture(count: Int): IosWrappedMotionFrames? {
            val profile = MotionOutputProfile.NATIVE_STORY_9_16
            if (count !in profile.minFrames..profile.maxFrames) return null
            return IosWrappedMotionFrames(WrappedMotionProbe(count))
        }
    }
}
