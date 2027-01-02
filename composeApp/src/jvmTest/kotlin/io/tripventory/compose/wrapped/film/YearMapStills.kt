package io.tripventory.compose.wrapped.film

import io.tripventory.compose.motion.host.YearMapFrameSource
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import io.tripventory.shared.domain.wrapped.YearMapPrivacy
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import kotlin.test.Test

/** Writes stills and film files for a person to look at; does nothing unless TRIPVENTORY_YEAR_MAP_STILLS names a folder. */
class YearMapStills {
    @Test
    fun stills() {
        val dir = System.getenv("TRIPVENTORY_YEAR_MAP_STILLS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
        val names = System.getenv("TRIPVENTORY_YEAR_MAP_FILM")?.split(',') ?: listOf("demo")
        val width = System.getenv("TRIPVENTORY_YEAR_MAP_WIDTH")?.toIntOrNull() ?: 540
        val times = System.getenv("TRIPVENTORY_YEAR_MAP_TIMES")?.split(',')?.map { it.toDouble() } ?: listOf(0.0, 0.5, 1.5, 3.0, 5.0, 7.0, 9.0, 11.5, 13.5, 14.95)
        val locale = System.getenv("TRIPVENTORY_YEAR_MAP_LOCALE") ?: "pl"
        dir.mkdirs()
        for (name in names) {
            val film = when (name) {
                "demo" -> YearMapFixture.demo.film(YearMapPrivacy())
                "one" -> YearMapFixture.one.film(YearMapPrivacy())
                "islands" -> YearMapFixture.islands.film(YearMapPrivacy())
                "busy" -> YearMapFixture.busy.film(YearMapPrivacy())
                "returns" -> YearMapFixture.returns.film(YearMapPrivacy())
                "ongoing" -> YearMapFixture.demo.copy(ongoing = true).film(YearMapPrivacy(showEarlier = false))
                "europe" -> YearMapFixture.europe.film(YearMapPrivacy())
                "crowd" -> YearMapFixture.crowd.film(YearMapPrivacy())
                "uncertain" -> YearMapFixture.uncertain.film(YearMapPrivacy())
                "figures" -> YearMapFixture.demo.film(YearMapPrivacy(figuresOnly = true))
                else -> checkNotNull(YearMapFilmFile.decode(File(name).readText())).film
            }
            val file = YearMapFilmFile(locale = locale, film = film, output = TravelFilmOutput(TravelFilmQuality.FULL_HD, 60, false))
            val label = File(name).nameWithoutExtension
            File(dir, "$label.json").writeText(YearMapFilmFile.encode(file))
            val height = width * 16 / 9
            val pixels = ByteArray(width * height * 4)
            YearMapFrameSource(file, width, height).use { source ->
                val started = System.nanoTime()
                for (time in times) {
                    val n = (time * 60).toInt()
                    if (n >= source.frameCount) continue
                    source.frame(n, pixels)
                    val image = Image.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL), pixels, width * 4)
                    File(dir, "$label-${n.toString().padStart(4, '0')}.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes)
                }
                val cameras = (70 until source.frameCount - 30).map { source.script.camera(source.script.timeline.microsAt(it)) }
                val steps = cameras.zipWithNext { a, b -> (a.matrix().map(YearMapProjection.point(b.lon, b.lat)) - androidx.compose.ui.geometry.Offset(540f, a.focusY.toFloat())).getDistance() to 300 * kotlin.math.abs(kotlin.math.ln(b.scale / a.scale)) }
                println("FLIGHT fastest step ${steps.maxOf { it.first }} px, zoom ${steps.maxOf { it.second }} px, standing frames ${steps.count { it.first + it.second < 0.001 }}")
                for (sight in source.script.timeline.sights) println("SIGHT ${sight.startMicros / 1000} ms x${(source.script.camera(sight.startMicros + sight.travelMicros).scale / source.script.world.scale * 10).toInt() / 10.0} ${sight.countries.joinToString(" ") { it.key }}")
                println("STILLS $label ${source.frameCount} frames, ${(System.nanoTime() - started) / 1_000_000 / times.size} ms each")
            }
        }
    }
}
