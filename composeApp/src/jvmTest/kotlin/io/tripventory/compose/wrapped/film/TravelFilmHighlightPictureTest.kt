package io.tripventory.compose.wrapped.film

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.globe.GlobeView
import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.wrapped.TravelFilmCaptions
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmStats
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TravelFilmHighlightPictureTest {
    private val highlights = TravelFilmFixture.highlights
    private fun words(locale: String) = TravelFilmWords(UiStrings(UiLanguages.fromTag(locale)))
    private fun story(kind: TravelFilmHighlightKind, locale: String) = assertNotNull(TravelFilmStory.of(highlights.getValue(kind), words(locale)))

    @Test
    fun theFixtureHasEveryKind() = assertEquals(TravelFilmHighlightKind.entries.toSet(), highlights.keys)

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun everyLineFitsThePicture() {
        registerSkikoComposeImplementation()
        val fonts = TravelFilmFrameSource.filmFonts()
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 16)
        fun fits(text: String, size: Float, width: Float, weight: FontWeight) {
            val measured = measurer.measure(text, TextStyle(fontSize = size.sp, fontWeight = weight, fontFamily = fonts.text), softWrap = false).size.width
            assertTrue(measured <= width, "$text: $measured of $width")
        }
        for (locale in listOf("pl", "en")) {
            for (key in TravelFilmCaptions.allKeys) fits(words(locale).story(key), TravelFilmPainter.CAPTION_SIZES.last(), TravelFilmPainter.CAPTION_WIDTH, FontWeight.Medium)
            for (kind in TravelFilmHighlightKind.entries) fits(story(kind, locale).headline, 17f, TravelFilmPainter.STORY_TITLE_WIDTH, FontWeight.Bold)
            for (month in 1..12) fits(words(locale).month(month), 36f, 320f, FontWeight.ExtraBold)
        }
    }

    @Test
    fun storiesArePolishOrEnglish() {
        for (kind in TravelFilmHighlightKind.entries) {
            val english = story(kind, "en")
            assertTrue(story(kind, "pl").headline != english.headline)
            for (locale in listOf("de", "es", "fr", "it", "pt")) {
                val other = story(kind, locale)
                assertEquals(listOf(english.headline, english.opening, english.caption), listOf(other.headline, other.opening, other.caption), "$kind in $locale")
            }
        }
        assertEquals("listopad", story(TravelFilmHighlightKind.PEAK_MONTH, "pl").opening)
        assertEquals("November", story(TravelFilmHighlightKind.PEAK_MONTH, "de").opening)
    }

    /** The film is made to be shown to others, so its owner speaks: "my", never "your". */
    @Test
    fun nothingInThePictureAddressesTheViewer() {
        val address = Regex("""\b(you|your|yours|ty|tw[oó]j\p{L}*|twoje\p{L}*|ciebie|tobie|znasz|trafisz)\b""", RegexOption.IGNORE_CASE)
        for (locale in listOf("pl", "en")) {
            val lines = TravelFilmCaptions.allKeys.map { words(locale).story(it) } + TravelFilmHighlightKind.entries.map { story(it, locale).spoken }
            for (line in lines) assertTrue(address.find(line) == null, line)
        }
    }

    @Test
    fun theStoryTellsTheFiguresOfItsOwnFilm() {
        for ((kind, film) in highlights) {
            val script = TravelFilmScript(film)
            val end = script.timeline.totalMicros - 1
            assertEquals(TravelFilmStats.of(film).air!!.km, script.kmAt(end), 0.001, "$kind")
            assertEquals(0.0, script.kmAt(0))
            assertEquals(film.highlight!!.places.size.takeIf { kind == TravelFilmHighlightKind.NEW_PLACES } ?: script.newPlacesAt(end), script.newPlacesAt(end))
        }
        val new = story(TravelFilmHighlightKind.NEW_PLACES, "en")
        assertEquals(listOf("10" to "countries new to my flights", "15" to "new airports"), new.figures)
    }

    @Test
    fun theCameraOfEveryHighlightMovesSmoothlyAndKeepsTheTraveller() {
        val size = Size(360f, 640f)
        for ((kind, film) in highlights) {
            val script = TravelFilmScript(film)
            val timeline = script.timeline
            val poses = List(timeline.totalFrames) { script.camera.poseAt(timeline.microsAt(it).toDouble()) }
            poses.zipWithNext().forEachIndexed { n, (a, b) ->
                assertTrue(GlobeVector.angle(a.target, b.target) < 0.09, "$kind: frame $n jumps")
                assertTrue(b.range / a.range in 0.9..1.1, "$kind: frame $n zooms")
            }
            // The distance film watches the whole Earth from afar, so a plane may pass behind it for a moment.
            if (kind == TravelFilmHighlightKind.DISTANCE) continue
            for (beat in timeline.beats) for (micros in listOf((beat.startMicros + beat.endMicros) / 2, beat.endMicros)) {
                val traveller = assertNotNull(script.layerAt(micros, reduced = false).traveller)
                val view = GlobeView(poses[(micros * 60 / 1_000_000).toInt()], size)
                val at = assertNotNull(view.project(traveller.position))
                assertTrue(view.isVisible(traveller.position) && at.x in 0f..size.width && at.y in 0f..size.height, "$kind: leg ${beat.index} leaves the picture: $at")
            }
        }
    }

    @Test
    fun everyHighlightDrawsAndItsFileGivesTheSamePicture() {
        for ((kind, film) in highlights) {
            val file = TravelFilmFile(locale = "en", film = film, output = TravelFilmOutput(motionBlur = false))
            val copy = assertNotNull(TravelFilmFile.decode(TravelFilmFile.encode("en", film, file.output)), "$kind")
            fun last(f: TravelFilmFile) = TravelFilmFrameSource(f, 54, 96, workers = 1).use { s -> ByteArray(54 * 96 * 4).also { s.frame(s.frameCount - 1, it) } }
            val picture = last(file)
            assertTrue(picture.toSet().size > 20, "$kind is empty")
            assertContentEquals(picture, last(copy), "$kind")
        }
    }
}
