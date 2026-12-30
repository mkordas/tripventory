package io.tripventory.compose.motion.export

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

/** One instance per serial writer. Only synthetic requests can cross this diagnostic bridge. */
@OptIn(ExperimentalForeignApi::class, InternalComposeUiApi::class)
class IosMotionFrames(story: Boolean) {
    // The SwiftUI preview runs without ComposeUIViewController and its usual registries.
    init { registerSkikoComposeImplementation() }

    private val profile = MotionOutputProfile.native(
        if (story) MotionFormat.STORY_9_16 else MotionFormat.PORTRAIT_4_5,
    )
    private val request = MotionSample.request(profile)
    val width = profile.width
    val height = profile.height
    val fps = profile.fps
    val count = request.outputFrames

    private val bitmap by lazy { ImageBitmap(width, height) }
    private val pixels by lazy { IntArray(width * height) }
    private val source by lazy {
        MotionShareFrames(request, MotionSample.snapshot,
            TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr),
            FontFamily.Default, count / 2, false, fullFrame = true)
    }

    /** Opaque ARGB words have BGRA byte order on arm64. Copy before releasing the pin. */
    @Throws(Exception::class)
    fun frame(index: Int): NSData {
        source.render(index, bitmap, captureCover = false)
        bitmap.readPixels(pixels)
        return pixels.usePinned { NSData.create(bytes = it.addressOf(0), length = pixels.size.toULong() * 4uL) }
    }
}
