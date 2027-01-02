package io.tripventory.compose.motion.host

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.fingerprint.FINGERPRINT_MATERIALS
import io.tripventory.compose.fingerprint.FingerprintGeometry
import io.tripventory.compose.fingerprint.FingerprintLayout
import io.tripventory.compose.fingerprint.FingerprintPoster
import io.tripventory.compose.fingerprint.FingerprintRings
import io.tripventory.compose.fingerprint.FingerprintWords
import io.tripventory.shared.domain.fingerprint.FingerprintLoopFile
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

/** Turns a loop file saved in the Travel Fingerprint into an MP4 on the same computer, with the renderer of the app. */
class FingerprintLoopHost(private val encoder: MotionLocalEncoder) {

    fun export(
        text: String, outDir: File, explicitlyAuthorized: Boolean,
        cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        val file = FingerprintLoopFile.decode(text) ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "not a Travel Fingerprint file")
        val material = FINGERPRINT_MATERIALS.firstOrNull { it.first.id == file.material }?.first
            ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "unknown material")
        val profile = file.profile
        TravelFilmFrameSource.registerCompose()
        val rings = runBlocking { FingerprintRings.load() }
        val layout = FingerprintLayout.of(file.countries.map { key -> rings[key]?.let { FingerprintGeometry.outline(key, it) } ?: FingerprintGeometry.placeholder(key) })
        val words = FingerprintWords(UiStrings(UiLanguages.fromTag(file.locale)), file.countries.size, file.continents)
        val scope = CanvasDrawScope()
        val poster = FingerprintPoster(layout, words, TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 64), TravelFilmFrameSource.filmFonts().text)
        val total = (poster.seconds * profile.fps).roundToInt()
        val size = Size(profile.width.toFloat(), profile.height.toFloat())
        val manifest = MessageDigest.getInstance("SHA-256").digest("tripventory.travel-fingerprint.export|$text|${profile.pinHash()}|$total".encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        return Surface.makeRaster(ImageInfo(profile.width, profile.height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)).use { surface ->
            val canvas = surface.canvas.asComposeCanvas()
            // The surface is owned by the enclosing use block; the same file writer/encoder
            // serves Travel Film, Year Map and this local loop without duplicating persistence.
            val source = object : FilmFrames {
                override val frameCount = total
                override fun frame(n: Int, into: ByteArray) {
                    scope.draw(Density(1f), LayoutDirection.Ltr, canvas, size) { with(poster) { loop(n / profile.fps.toFloat(), material) } }
                    surface.makeImageSnapshot().use { image -> checkNotNull(image.peekPixels()?.buffer?.bytes) { "Frame $n has no pixels" }.copyInto(into) }
                }
                override fun close() = Unit
            }
            FilmFiles.encode(encoder, source, profile, outDir, "tripventory-fingerprint-loop-${file.countries.size}", manifest, cancelled, onProgress)
        }
    }
}
