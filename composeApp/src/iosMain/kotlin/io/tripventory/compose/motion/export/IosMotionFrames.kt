package io.tripventory.compose.motion.export

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.create

/** AVFoundation accepts only an opaque, deterministic sequence of frames. */
@OptIn(ExperimentalForeignApi::class)
interface IosMovieFrameSource {
    val width: Int
    val height: Int
    val fps: Int
    val count: Int
    /** Only the dedicated private Timeline source may request the longer native output. */
    val durationLimitSeconds: Int get() = 60
    @Throws(Exception::class)
    fun frame(index: Int): NSData
}

/** One instance per serial writer. The diagnostic constructor remains synthetic-only. */
@OptIn(ExperimentalForeignApi::class, InternalComposeUiApi::class)
class IosMotionFrames private constructor(
    private val request: MotionLocalExportRequest,
    private val diagnostic: Boolean,
) : IosMovieFrameSource {
    constructor(story: Boolean) : this(MotionSample.request(MotionOutputProfile.native(
        if (story) MotionFormat.STORY_9_16 else MotionFormat.PORTRAIT_4_5,
    )), true)

    internal constructor(request: MotionLocalExportRequest) : this(request, false)
    // The SwiftUI preview runs without ComposeUIViewController and its usual registries.
    init { if (diagnostic) registerSkikoComposeImplementation() }

    private val profile = request.profile
    private var cover: ByteArray? = null
    internal fun poster(): ByteArray = checkNotNull(cover)
    override val width = profile.width
    override val height = profile.height
    override val fps = profile.fps
    override val count = request.outputFrames

    private val bitmap by lazy { ImageBitmap(width, height) }
    private val pixels by lazy { IntArray(width * height) }
    private val source by lazy {
        MotionShareFrames(request, if (diagnostic) MotionSample.snapshot else
            MotionFactValidator.decodeCanonical(requireNotNull(request.authorizedRevision.canonicalFacts)),
            TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr),
            FontFamily.Default, count / 2, false, fullFrame = true)
    }

    /** Opaque ARGB words have BGRA byte order on arm64. Copy before releasing the pin. */
    @Throws(Exception::class)
    override fun frame(index: Int): NSData {
        source.render(index, bitmap, captureCover = !diagnostic && cover == null)?.let { cover = it.coverPng }
        bitmap.readPixels(pixels)
        return pixels.usePinned { NSData.create(bytes = it.addressOf(0), length = pixels.size.toULong() * 4uL) }
    }
}
