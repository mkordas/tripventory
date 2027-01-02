package io.tripventory.compose.motion.host

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.aircraft.AircraftCast
import io.tripventory.compose.aircraft.AircraftFlights
import io.tripventory.compose.aircraft.AircraftStudio
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.globe.GlobeGeography
import io.tripventory.compose.globe.GlobeImagery
import io.tripventory.compose.globe.GlobeCoasts
import io.tripventory.compose.globe.GlobeCraft
import io.tripventory.compose.globe.GlobeRenderer
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.compose.wrapped.film.TravelFilmFonts
import io.tripventory.compose.wrapped.film.TravelFilmPainter
import io.tripventory.compose.wrapped.film.TravelFilmScript
import io.tripventory.compose.wrapped.film.TravelFilmWords
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Renders the frames of a film with the same painter as the preview. Several workers draw ahead, each with its own canvas and
 * buffers; frames depend only on their number, so the result does not depend on how many workers there are.
 */
internal class TravelFilmFrameSource(
    file: TravelFilmFile, val width: Int, val height: Int, private val fps: Int = file.output.fps, private val motionBlur: Boolean = file.output.motionBlur,
    workers: Int = Runtime.getRuntime().availableProcessors(),
    /** Folder with the vehicle pictures and their manifest; null draws silhouettes. */
    craftDir: File? = null,
) : FilmFrames {
    private val words: TravelFilmWords
    val script: TravelFilmScript
    private val imagery: GlobeImagery
    private val closeUp: GlobeImagery.CloseUp?
    private val coasts: GlobeCoasts?
    private val cast: AircraftCast
    private val craft: GlobeCraft?
    private val signature = file.signature
    private val look = file.look
    private val rings = runBlocking { registerCompose(); GlobeGeography.ensureLoaded() }
    private val workers = workers.coerceIn(1, 8)
    private val pool = Executors.newFixedThreadPool(this.workers) { Thread(it, "travel-film").apply { isDaemon = true } }
    private val canvases = ThreadLocal.withInitial { Worker() }
    private val ahead = HashMap<Int, Future<ByteArray>>()
    private var requested = 0

    init {
        val language = UiLanguages.fromTag(file.locale)
        words = TravelFilmWords(UiStrings(language))
        // Load every shared table before the workers read it.
        TerritoryNames.allFor(language)
        TerritoryNames.allFor(UiLanguages.fromTag("en"))
        words.text("travelFilm.title")
        words.story("travelFilm.title")
        script = TravelFilmScript(file.film)
        imagery = checkNotNull(runBlocking { GlobeImagery.load() }) { "The satellite pictures could not be read" }
        closeUp = script.closeUp?.let { place -> checkNotNull(runBlocking { GlobeImagery.closeUp(place) }) { "The city lights could not be read" } }
        coasts = if (script.nearGround) checkNotNull(runBlocking { GlobeCoasts.load() }) { "The coasts could not be read" } else null
        // A missing model must use the same picture/silhouette fallback as the preview.
        cast = if (script.film.legs.none { it.aircraft != null }) AircraftCast.EMPTY
            else runBlocking { cancellableRunCatching { AircraftStudio.open()?.let { AircraftFlights.cast(it, script.film) } }.getOrNull() ?: AircraftCast.EMPTY }
        craft = craftDir?.let { dir -> runBlocking { GlobeCraft.load(script.vehicles) { name -> File(dir, name).takeIf(File::isFile)?.readBytes() } } }
        check(rings.isNotEmpty()) { "The globe could not be read" }
    }

    override val frameCount: Int get() = script.timeline.frames(fps)

    /** Copies frame [n] as RGBA. Reading in order lets the workers prepare the following frames meanwhile. */
    override fun frame(n: Int, into: ByteArray) {
        if (n != requested) { ahead.values.forEach { it.cancel(false) }; ahead.clear() }
        // Only reading in order makes the following frames worth preparing.
        val prepared = if (n == requested) ahead() else 1
        for (k in n until minOf(n + prepared, frameCount)) ahead.getOrPut(k) { pool.submit(Callable { canvases.get().render(k) }) }
        requested = n + 1
        val pixels = try { checkNotNull(ahead.remove(n)).get() } catch (e: ExecutionException) { throw e.cause ?: e }
        pixels.copyInto(into)
    }

    /** A frame in 4K takes 33 MB, so fewer of them wait for the encoder. */
    private fun ahead() = if (width > 1080) workers + 1 else workers * 2

    override fun close() { pool.shutdownNow() }

    private inner class Worker {
        private val info = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)
        private val surface = Surface.makeRaster(info)
        private val blur = CameraMotionBlur(width, height)
        private val painter = TravelFilmPainter(script, words, GlobeRenderer(rings), imagery,
            TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 256), filmFonts(), closeUp, signature, look, coasts, craft = craft, cast = cast)

        fun render(n: Int): ByteArray {
            val micros = script.timeline.microsAt(n, fps)
            val size = Size(width.toFloat(), height.toFloat())
            val canvas = surface.canvas.asComposeCanvas()
            painter.drawGlobe(canvas, size, micros)
            if (motionBlur) {
                // Half of the time between two frames, the usual shutter of a film camera.
                val open = 250_000L / fps
                fun at(t: Long) = painter.view(size, t.coerceIn(0, script.timeline.totalMicros))
                val sharp = pixels(n)
                val soft = blur.apply(sharp, at(micros - open), at(micros), at(micros + open))
                if (soft !== sharp) Image.makeRaster(info, soft, width * 4).use { surface.canvas.drawImage(it, 0f, 0f) }
            }
            painter.drawOver(canvas, size, micros)
            return pixels(n)
        }

        private fun pixels(n: Int): ByteArray {
            val image = surface.makeImageSnapshot()
            try {
                return checkNotNull(image.peekPixels()?.buffer?.bytes) { "Frame $n has no pixels" }
            } finally {
                image.close()
            }
        }
    }

    companion object {
        @OptIn(InternalComposeUiApi::class)
        internal fun registerCompose() = registerSkikoComposeImplementation()

        fun filmFonts(): TravelFilmFonts {
            fun font(name: String, weight: FontWeight) =
                Font("film-$name", checkNotNull(readBundledResourceBytesSyncOrNull("font/$name")) { "Missing font $name" }, weight)
            return TravelFilmFonts(
                FontFamily(font("inter_medium.otf", FontWeight.Medium), font("inter_bold.otf", FontWeight.Bold), font("inter_extrabold.otf", FontWeight.ExtraBold)),
                FontFamily(font("geist_black.ttf", FontWeight.Black)),
                FontFamily(font("atlas_flags.ttf", FontWeight.Normal)),
            )
        }
    }
}
