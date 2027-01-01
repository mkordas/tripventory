package io.tripventory.compose.motion.host

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.compose.wrapped.film.YEAR_MAP_MARK
import io.tripventory.compose.wrapped.film.YearMapPainter
import io.tripventory.compose.wrapped.film.YearMapScript
import io.tripventory.compose.wrapped.film.YearMapWords
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** Turns a saved file of "My year on the map" into an MP4 on the same computer, under the same rules as [TravelFilmHost]. */
class YearMapFilmHost(private val encoder: MotionLocalEncoder, private val profileOf: (YearMapFilmFile) -> MotionOutputProfile = { it.profile }) {
    fun export(
        filmText: String, outDir: File, explicitlyAuthorized: Boolean,
        cancelled: () -> Boolean = { false }, onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        val file = YearMapFilmFile.decode(filmText) ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "not a year map film file")
        val profile = profileOf(file)
        return YearMapFrameSource(file, profile.width, profile.height, profile.fps).use { source ->
            val manifest = MessageDigest.getInstance("SHA-256")
                .digest("${YearMapFilmFile.SCHEMA}|export|$filmText|${profile.pinHash()}|${source.frameCount}".encodeToByteArray()).joinToString("") { "%02x".format(it) }
            FilmFiles.encode(encoder, source, profile, outDir, "tripventory-${file.slug}-${file.output.quality.label}${profile.fps}", manifest, cancelled, onProgress)
        }
    }
}

/** Draws the frames with the painter of the preview. A few workers draw ahead; a frame depends only on its number. */
internal class YearMapFrameSource(
    file: YearMapFilmFile, val width: Int, val height: Int, private val fps: Int = file.output.fps, workers: Int = Runtime.getRuntime().availableProcessors(),
) : FilmFrames {
    private val rings = runBlocking { registerCompose(); WorldMapData.ensureLoaded() }
    private val film = file.film
    private val language = UiLanguages.fromTag(file.locale)
    val words = YearMapWords(UiStrings(language))
    val script: YearMapScript
    private val workers = workers.coerceIn(1, 8)
    private val pool = Executors.newFixedThreadPool(this.workers) { Thread(it, "year-map-film").apply { isDaemon = true } }
    private val canvases = ThreadLocal.withInitial { Worker() }
    private val ahead = HashMap<Int, Future<ByteArray>>()
    private var requested = 0

    init {
        // Load every shared table before the workers read it.
        TerritoryNames.allFor(language)
        TerritoryNames.allFor(UiLanguages.fromTag("en"))
        script = YearMapScript(file.film, rings)
        words.transcript(file.film)
    }

    override val frameCount: Int get() = script.timeline.frames(fps)

    override fun frame(n: Int, into: ByteArray) {
        if (n != requested) { ahead.values.forEach { it.cancel(false) }; ahead.clear() }
        val prepared = if (n == requested) workers + 1 else 1
        for (k in n until minOf(n + prepared, frameCount)) if (k !in ahead) ahead[k] = pool.submit(Callable { canvases.get().render(script.timeline.microsAt(k, fps)) })
        requested = n + 1
        val pixels = try { checkNotNull(ahead.remove(n)).get() } catch (e: ExecutionException) { throw e.cause ?: e }
        pixels.copyInto(into)
    }

    internal fun posterBoxes() = pool.submit(Callable { canvases.get().painter.posterBoxes() }).get()

    override fun close() { pool.shutdownNow() }

    /** Compose builds the native side of a path when it is first drawn, so workers must not share one: each has a map of its own. */
    private inner class Worker {
        private val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        val painter = YearMapPainter(YearMapScript(film, rings), words, TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 64), TravelFilmFrameSource.filmFonts(), mark())

        fun render(micros: Long): ByteArray {
            painter.draw(surface.canvas.asComposeCanvas(), Size(width.toFloat(), height.toFloat()), micros)
            val image = surface.makeImageSnapshot()
            try {
                return checkNotNull(image.peekPixels()?.buffer?.bytes) { "No pixels" }
            } finally {
                image.close()
            }
        }
    }

    private companion object {
        @OptIn(InternalComposeUiApi::class)
        fun registerCompose() = registerSkikoComposeImplementation()

        fun mark(): ImageBitmap = Image.makeFromEncoded(checkNotNull(readBundledResourceBytesSyncOrNull(YEAR_MAP_MARK)) { "Missing brand mark" }).toComposeImageBitmap()
    }
}
