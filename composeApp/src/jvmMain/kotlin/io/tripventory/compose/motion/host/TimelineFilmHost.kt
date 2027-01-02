package io.tripventory.compose.motion.host

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asComposeCanvas
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import io.tripventory.compose.UiLanguage
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.compose.timelinefilm.FILM_WIDTH
import io.tripventory.compose.timelinefilm.FileTimelineSource
import io.tripventory.compose.timelinefilm.TimelineFilmPainter
import io.tripventory.compose.timelinefilm.TimelineGlobe
import io.tripventory.compose.timelinefilm.TimelineModels
import io.tripventory.compose.timelinefilm.TimelinePlaceNames
import io.tripventory.compose.timelinefilm.TimelineScenery
import io.tripventory.compose.timelinefilm.TimelineWords
import io.tripventory.compose.timelinefilm.TimelineWorldAtlas
import io.tripventory.compose.wrapped.film.YEAR_MAP_MARK
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.timeline.TimelineAnalyzer
import io.tripventory.shared.domain.timeline.TimelineDecoder
import io.tripventory.shared.domain.timeline.TimelineDemo
import io.tripventory.shared.domain.timeline.TimelineEdits
import io.tripventory.shared.domain.timeline.TimelineFacts
import io.tripventory.shared.domain.timeline.TimelineHistory
import io.tripventory.shared.domain.timeline.TimelineJourneys
import io.tripventory.shared.domain.timeline.TimelineLength
import io.tripventory.shared.domain.timeline.TimelinePlan
import io.tripventory.shared.domain.timeline.TimelinePlanner
import io.tripventory.shared.domain.timeline.TimelineReadException
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future

/** The film of a Google Timeline file on a computer, drawn from the same analysis, plan and painter as in the app. */
internal class TimelineFilmHost(private val encoder: MotionLocalEncoder) {
    /** A null [file] is the public example. */
    fun export(file: File?, edits: TimelineEdits, language: UiLanguage, outDir: File, explicitlyAuthorized: Boolean, cancelled: () -> Boolean = { false }, onProgress: (Int, Int) -> Unit = { _, _ -> }): MotionHostResult {
        if (!explicitlyAuthorized) return MotionHostResult.Refused(MotionHostRefusal.NOT_AUTHORIZED)
        val history = try { runBlocking { read(file) } } catch (e: TimelineReadException) { return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, e.problem.name) }
        val profile = MotionOutputProfile.timelineFilm(TimelineLength.RATE)
        val plan = runBlocking { plan(history, if (edits.from == null) edits.ofYear(TimelineJourneys.latest(history)) else edits) } ?: return MotionHostResult.Refused(MotionHostRefusal.INVALID_SCRIPT, "no journey to show")
        if (plan.pictures !in profile.minFrames..profile.maxFrames)
            return MotionHostResult.Refused(MotionHostRefusal.UNSUPPORTED_PROFILE, "${plan.pictures} frames")
        return TimelineFrames(plan, language).use { source ->
            FilmFiles.encode(encoder, source, profile, outDir, "tripventory-timeline-${plan.year}-${plan.seconds}s", plan.revision, cancelled, onProgress)
        }
    }

    companion object {
        suspend fun plan(history: TimelineHistory, edits: TimelineEdits): TimelinePlan? { val atlas = TimelineWorldAtlas.load(); return TimelinePlanner.plan(TimelineJourneys.find(TimelineFacts(history, atlas, edits), atlas), edits.length) }

        suspend fun read(file: File?): TimelineHistory {
            val decoder = TimelineDecoder()
            if (file == null) TimelineDemo.export().pieces().forEach { decoder.feed(it.encodeToByteArray()) } else FileTimelineSource(file).read { piece, size -> decoder.feed(piece, size) }
            return TimelineAnalyzer(TimelineWorldAtlas.load()).analyze(listOf(decoder.finish()))
        }
    }
}

internal class TimelineFrames(val plan: TimelinePlan, language: UiLanguage, private val width: Int = FILM_WIDTH, workers: Int = Runtime.getRuntime().availableProcessors()) : FilmFrames {
    private val height = width * 16 / 9
    private val scenery = runBlocking { registerCompose(); UiStrings.ensureLoaded(language); TerritoryNames.ensureLoaded(language); TimelineScenery(TimelineGlobe.load(WorldMapData.ensureLoaded()), TimelineModels.load()) }
    val words = TimelineWords(UiStrings(language), runBlocking { TimelinePlaceNames.load(language) })
    private val workers = workers.coerceIn(1, 8)
    private val pool = Executors.newFixedThreadPool(this.workers) { Thread(it, "timeline-film").apply { isDaemon = true } }
    private val canvases = ThreadLocal.withInitial { Worker() }
    private val ahead = HashMap<Int, Future<ByteArray>>()

    override val frameCount get() = plan.pictures

    override fun frame(n: Int, into: ByteArray) {
        for (k in n until minOf(n + workers + 1, frameCount)) if (k !in ahead) ahead[k] = pool.submit(Callable { canvases.get().render(k) })
        checkNotNull(ahead.remove(n)).get().copyInto(into)
    }

    override fun close() { pool.shutdownNow() }

    /** Each worker has a painter with a drawing board of its own; the globe and the models are only read. */
    private inner class Worker {
        private val surface = Surface.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL))
        private val painter = TimelineFilmPainter(
            plan, scenery, words,
            TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 64), TravelFilmFrameSource.filmFonts(),
            Image.makeFromEncoded(checkNotNull(readBundledResourceBytesSyncOrNull(YEAR_MAP_MARK))).toComposeImageBitmap(),
        )

        fun render(n: Int): ByteArray {
            if (width == FILM_WIDTH) painter.film(surface.canvas.asComposeCanvas(), n) else painter.draw(surface.canvas.asComposeCanvas(), Size(width.toFloat(), height.toFloat()), n / TimelineLength.PICTURES)
            return surface.makeImageSnapshot().use { image ->
                val pixels = checkNotNull(image.peekPixels()) { "No pixels" }
                try { checkNotNull(pixels.buffer?.bytes) { "No pixels" } } finally { pixels.close() }
            }
        }
    }

    private companion object {
        @OptIn(InternalComposeUiApi::class)
        fun registerCompose() = registerSkikoComposeImplementation()
    }
}
