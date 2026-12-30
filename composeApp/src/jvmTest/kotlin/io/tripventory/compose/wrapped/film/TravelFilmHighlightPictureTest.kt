package io.tripventory.compose.wrapped.film

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.UiTextTravelFilm
import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmLook
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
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
    private fun story(kind: TravelFilmHighlightKind?, locale: String) = TravelFilmStory.of(highlights[kind] ?: TravelFilmFixture.year, words(locale))
    private val everyKind = TravelFilmHighlightKind.entries + null

    @Test
    fun theFixtureHasEveryKind() = assertEquals(TravelFilmHighlightKind.entries.toSet(), highlights.keys)

    @OptIn(InternalComposeUiApi::class)
    @Test
    fun everyLineFitsThePicture() {
        registerSkikoComposeImplementation()
        val fonts = TravelFilmFrameSource.filmFonts()
        val measurer = TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 16)
        fun fits(text: String, size: Float, weight: FontWeight, face: FontFamily = fonts.text, width: Float = TravelFilmPainter.TYPE_WIDTH) {
            val measured = measurer.measure(text, TextStyle(fontSize = size.sp, fontWeight = weight, fontFamily = face), softWrap = false).size.width
            assertTrue(measured <= width, "$text: $measured")
        }
        for (locale in listOf("pl", "en", "de", "es", "fr", "it", "pt")) for (kind in everyKind) {
            val story = story(kind, locale)
            fits(story.headline, TravelFilmPainter.HEADLINE_SIZES.last(), FontWeight.Bold, width = TravelFilmPainter.HEADLINE_WIDTH)
            fits(story.lines.first(), TravelFilmPainter.LINE_SIZES.last(), FontWeight.Bold)
            for (line in story.lines.drop(1)) fits(line, TravelFilmPainter.SMALL_SIZES.last(), FontWeight.Medium)
            for (word in story.opening.split(' ')) fits(word, TravelFilmPainter.OPENING_SIZES[2], FontWeight.Black, fonts.display)
            assertTrue(story.lines.size <= 3, "$kind in $locale")
        }
        // The display face is a subset: a missing letter would come from another font.
        val letters = everyKind.flatMap { kind -> listOf("pl", "en", "de", "es", "fr", "it", "pt").map { story(kind, it) } }.joinToString("") { it.opening + it.hero + it.codes.joinToString("") }
        val face = checkNotNull(org.jetbrains.skia.FontMgr.default.makeFromData(org.jetbrains.skia.Data.makeFromBytes(checkNotNull(readBundledResourceBytesSyncOrNull("font/geist_black.ttf")))))
        assertEquals("", displayText(letters).filter { face.getUTF32Glyph(it.code) == 0.toShort() })
    }

    @Test
    fun storiesArePolishOrEnglish() {
        for (kind in TravelFilmHighlightKind.entries) {
            val english = story(kind, "en")
            assertTrue(story(kind, "pl").headline != english.headline)
            for (locale in listOf("de", "es", "fr", "it", "pt")) {
                val other = story(kind, locale)
                assertEquals(listOf(english.headline, english.opening), listOf(other.headline, other.opening), "$kind in $locale")
            }
        }
        assertEquals("Mój najdłuższy lot", story(TravelFilmHighlightKind.LONGEST_FLIGHT, "pl").opening)
        assertTrue("listopad" in story(TravelFilmHighlightKind.PEAK_MONTH, "pl").lines.first())
        assertTrue("November" in story(TravelFilmHighlightKind.PEAK_MONTH, "de").lines.first())
        // The film of the year speaks the language of the app; only its comparison is missing outside Polish and English.
        assertEquals(words("de").text(UiTextTravelFilm.TITLE) + " 2026", story(null, "de").opening)
        assertEquals("Mój 2026 z orbity", story(null, "pl").opening)
    }

    /** The film is made to be shown to others, so its owner speaks: "my", never "your". */
    @Test
    fun nothingInThePictureAddressesTheViewer() {
        val address = Regex("""\b(you|your|yours|ty|tw[oó]j\p{L}*|twoje\p{L}*|ciebie|tobie|znasz|trafisz)\b""", RegexOption.IGNORE_CASE)
        for (locale in listOf("pl", "en")) {
            val lines = everyKind.flatMap { kind -> story(kind, locale).let { listOf(it.opening, it.spoken) } }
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
        for (kind in everyKind) for (locale in listOf("pl", "en", "de")) {
            val script = TravelFilmScript(highlights[kind] ?: TravelFilmFixture.year)
            val story = story(kind, locale)
            assertEquals(story.hero, script.counter(story, script.timeline.totalMicros - 1, words(locale)), "The running figure of $kind ends as the answer.")
        }
        val new = story(TravelFilmHighlightKind.NEW_PLACES, "en")
        assertEquals("15" to listOf("new airports", "10 countries new to my flights"), new.hero to new.lines)
        assertEquals(15, new.codes.size)
    }

    @Test
    fun comparisonsAreTrueForShortAndLongDistances() {
        val words = words("en")
        fun story(km: Double) = TravelFilmStory.of(highlights.getValue(TravelFilmHighlightKind.DISTANCE).let { it.copy(legs = listOf(it.legs.first().copy(distanceKm = km))) }, words)
        assertEquals("25%", story(10_019.0).hero)
        assertEquals("of the way around the Earth", story(10_019.0).lines.first())
        assertTrue(story(10_019.0).lines.none { "Moon" in it }, "Three percent of the way to the Moon is no comparison.")
        assertEquals("2.5×", story(100_187.0).hero)
        assertEquals("26% of the way to the Moon", story(100_187.0).lines.last())
        assertEquals("2× the distance to the Moon", story(768_800.0).lines.last().replace("2.0", "2"))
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
                val view = script.view(size, micros, reduced = false)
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
            val looks = TravelFilmTheme.entries.flatMap { listOf(TravelFilmLook(it), TravelFilmLook(it, flags = true)) }.map { last(file.copy(look = it)).toList() }
            assertEquals(looks.size, looks.distinct().size, "$kind: every look and the flags change the picture")
        }
    }

    /** Still labels are not motion: without them, a person who reduces motion could not see which flags they chose. */
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun reducedMotionKeepsTheLabelsOfTheLastPicture() {
        registerSkikoComposeImplementation()
        val script = TravelFilmScript(highlights.getValue(TravelFilmHighlightKind.LONGEST_FLIGHT))
        fun last(flags: Boolean): List<Int> {
            val picture = androidx.compose.ui.graphics.ImageBitmap(360, 640)
            TravelFilmPainter(script, words("en"), io.tripventory.compose.globe.GlobeRenderer(emptyList()), null,
                TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 16), TravelFilmFrameSource.filmFonts(), look = TravelFilmLook(flags = flags))
                .drawOver(androidx.compose.ui.graphics.Canvas(picture), Size(360f, 640f), script.timeline.totalMicros - 1, reduced = true)
            return IntArray(360 * 640).also { picture.readPixels(it) }.toList()
        }
        assertTrue(last(flags = false) != last(flags = true))
    }

    /** In every direction and at every distance, from a hop over Poland to the other side of the Earth. */
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun theLastPictureOfOneFlightNamesBothEnds() {
        registerSkikoComposeImplementation()
        val places = with(TravelFilmFixture) { listOf(KRK, WAW, FRA, LHR, FNC, JFK, SFO, HND, HKG, DOH, GRU, AKL, ZQN, SYD) }
        val resolver = createFontFamilyResolver()
        val films = places.flatMap { from -> places.filter { it != from }.mapNotNull { TravelFilmFixture.singleOrNull(from, it) } }
            // Nobody flies farther without a stop, and one picture cannot hold two opposite points of the Earth.
            .filter { checkNotNull(it.legs.single().distanceKm) < 16_100 }
        assertTrue(films.size > 120, "${films.size}")
        val missing = films.flatMap { film ->
            val script = TravelFilmScript(film)
            listOf(false, true).mapNotNull { flags ->
                val painter = TravelFilmPainter(script, words("en"), io.tripventory.compose.globe.GlobeRenderer(emptyList()), null,
                    TextMeasurer(resolver, Density(1f), LayoutDirection.Ltr, 16), TravelFilmFrameSource.filmFonts(), look = TravelFilmLook(flags = flags))
                painter.drawOver(androidx.compose.ui.graphics.Canvas(androidx.compose.ui.graphics.ImageBitmap(360, 640)), Size(360f, 640f), script.timeline.totalMicros - 1, reduced = false)
                "${film.slug} flags=$flags ${painter.finaleNames}".takeIf { painter.finaleNames.size != 2 }
            }
        }
        assertEquals(emptyList(), missing, "${missing.size}")
    }

    /** Short routes in Europe put many places close together; their names keep a clear distance or are left out. */
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun theNamesOfTheLastPictureStandApart() {
        registerSkikoComposeImplementation()
        val film = with(TravelFilmFixture) { TravelFilmData(2026, listOf(flight(KRK, FRA), flight(FRA, LHR), flight(LHR, WAW), flight(WAW, KRK), flight(KRK, WAW))) }
        for (flags in listOf(false, true)) {
            val script = TravelFilmScript(film)
            val painter = TravelFilmPainter(script, words("en"), io.tripventory.compose.globe.GlobeRenderer(emptyList()), null,
                TextMeasurer(createFontFamilyResolver(), Density(1f), LayoutDirection.Ltr, 16), TravelFilmFrameSource.filmFonts(), look = TravelFilmLook(flags = flags))
            painter.drawOver(androidx.compose.ui.graphics.Canvas(androidx.compose.ui.graphics.ImageBitmap(360, 640)), Size(360f, 640f), script.timeline.totalMicros - 1)
            val boxes = painter.finaleBoxes
            assertTrue(boxes.size >= 3, "$boxes")
            for ((i, a) in boxes.withIndex()) for (b in boxes.drop(i + 1)) {
                val across = maxOf(a.left, b.left) - minOf(a.right, b.right)
                val down = maxOf(a.top, b.top) - minOf(a.bottom, b.bottom)
                assertTrue(across >= 12f || down >= 6f, "$a $b")
            }
        }
    }

    @Test
    fun theFilmOfOneFlightNamesItsDestinationAndClaimsNoRecord() {
        val tokyo = TravelFilmStory.of(TravelFilmFixture.single(TravelFilmFixture.WAW, TravelFilmFixture.HND), words("pl"))
        assertEquals("Kierunek Tokyo" to "Mój lot · 2026", tokyo.opening to tokyo.headline)
        assertTrue("najdłuższy" !in tokyo.spoken && tokyo.lines.first() == "km · Warsaw → Tokyo", tokyo.spoken)
        val short = TravelFilmFixture.single(TravelFilmFixture.KRK, TravelFilmFixture.WAW, day = null)
        assertEquals("Bound for Warsaw", TravelFilmStory.of(short, words("en")).opening)
        // A name that the display face cannot set in large type is replaced by the airport code.
        for (name in listOf("Thiruvananthapuram", "\u0110\u00e0 N\u1eb5ng", "Santa Maria do Mar Azul")) {
            val leg = short.legs.single()
            assertEquals("Kierunek WAW", TravelFilmStory.of(short.copy(legs = listOf(leg.copy(to = leg.to.copy(name = name)))), words("pl")).opening)
        }
    }

    @Test
    fun theYearCountsHelicopterRidesOnALineOfTheirOwnAndNeverDrives() {
        val f = TravelFilmFixture
        val drives = listOf(f.drive(f.KRK, f.WAW), f.drive(f.WAW, f.KRK))
        val mixed = TravelFilmData(2026, listOf(f.flight(f.KRK, f.FRA), f.helicopter(f.WLG, f.PCN)) + drives)
        assertEquals("1 lot helikopterem", TravelFilmStory.of(mixed, words("pl")).lines[2])
        assertEquals("1 helicopter ride", TravelFilmStory.of(mixed, words("en")).lines[2])
        assertTrue("1 lot" == TravelFilmStory.of(mixed, words("pl")).lines[1], "A helicopter is not one of the flights.")
        // Only roads: the places are counted, because trips by car are often not recorded.
        val road = TravelFilmStory.of(TravelFilmData(2026, drives), words("pl"))
        assertEquals("2" to listOf("miejsca na trasie"), road.hero to road.lines)
    }
}
