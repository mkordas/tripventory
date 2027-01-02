package io.tripventory.compose.wrapped.film

import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmLook
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import kotlin.test.Test

/** The looks named in TRIPVENTORY_FILM_THEME, separated by commas, with flags when TRIPVENTORY_FILM_FLAGS is 1. */
private val looks get() = (System.getenv("TRIPVENTORY_FILM_THEME")?.takeIf { it.isNotBlank() }?.split(',')?.map(TravelFilmTheme::valueOf) ?: listOf(TravelFilmTheme.NIGHT))
    .map { TravelFilmLook(it, System.getenv("TRIPVENTORY_FILM_FLAGS") == "1") }

/** Writes stills for a person to look at; does nothing unless TRIPVENTORY_FILM_STILLS names a folder. */
class TravelFilmStills {
    /** Writes the film files that the real exporter reads, for a manual check of whole MP4s. */
    @Test
    fun films() {
        val dir = System.getenv("TRIPVENTORY_FILM_FILES")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        dir.mkdirs()
        val short = TravelFilmFixture.year.copy(legs = listOf(TravelFilmFixture.flight(TravelFilmFixture.WAW, TravelFilmFixture.TBS), TravelFilmFixture.recordedFerry))
        for (look in looks) for ((kind, film) in TravelFilmFixture.highlights) File(dir, "${look.theme.name.lowercase()}-highlight-${kind.name.lowercase()}.json").writeText(TravelFilmFile.encode("pl", film, TravelFilmOutput(fps = 30), look = look))
        for (look in looks) for (quality in TravelFilmQuality.entries) for (fps in listOf(30, 60)) for ((name, film) in listOf("year" to TravelFilmFixture.year, "short" to short)) {
            File(dir, "${look.theme.name.lowercase()}-$name-${quality.label}$fps.json").writeText(TravelFilmFile.encode("pl", film, TravelFilmOutput(quality, fps), look = look))
        }
    }

    /** The film of the year, or the highlights named in TRIPVENTORY_FILM_HIGHLIGHT, separated by commas; YEAR is the year itself. */
    @Test
    fun stills() {
        for (look in looks) for (name in System.getenv("TRIPVENTORY_FILM_HIGHLIGHT")?.split(',') ?: listOf(null)) stills(name?.takeIf { it != "YEAR" }?.let(TravelFilmHighlightKind::valueOf), look)
    }

    private fun stills(kind: TravelFilmHighlightKind?, look: TravelFilmLook) {
        val dir = System.getenv("TRIPVENTORY_FILM_STILLS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        val step = System.getenv("TRIPVENTORY_FILM_STEP")?.toIntOrNull() ?: 12
        val from = System.getenv("TRIPVENTORY_FILM_FROM")?.toIntOrNull() ?: 0
        val width = System.getenv("TRIPVENTORY_FILM_WIDTH")?.toIntOrNull() ?: 270
        val count = System.getenv("TRIPVENTORY_FILM_COUNT")?.toIntOrNull() ?: 1000
        dir.mkdirs()
        val height = width * 16 / 9
        val pixels = ByteArray(width * height * 4)
        // A saved film file can take the place of the synthetic year.
        val saved = System.getenv("TRIPVENTORY_FILM_FILE")?.takeIf { it.isNotBlank() }?.let { checkNotNull(TravelFilmFile.decode(File(it).readText())).film }
        TravelFilmFrameSource(TravelFilmFile(locale = System.getenv("TRIPVENTORY_FILM_LOCALE") ?: "pl", film = (TravelFilmFixture.highlights[kind] ?: saved ?: TravelFilmFixture.year).let { if (System.getenv("TRIPVENTORY_FILM_AIRCRAFT") == "1") TravelFilmFixture.withAircraft(it) else it },
            output = TravelFilmOutput(motionBlur = System.getenv("TRIPVENTORY_FILM_BLUR") != "0"), look = look), width, height, craftDir = System.getenv("TRIPVENTORY_FILM_CRAFT")?.takeIf { it.isNotBlank() }?.let(::File)).use { source ->
            var done = 0
            val started = System.nanoTime()
            for (n in from until source.frameCount step step) {
                if (done++ == count) break
                source.frame(n, pixels)
                val image = Image.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL), pixels, width * 4)
                File(dir, "${look.theme.name.lowercase()}-${kind?.name?.lowercase() ?: "frame"}-${n.toString().padStart(5, '0')}.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
            }
            println("STILLS $done of ${source.frameCount} frames, ${(System.nanoTime() - started) / 1_000_000 / done} ms each")
        }
    }
}
