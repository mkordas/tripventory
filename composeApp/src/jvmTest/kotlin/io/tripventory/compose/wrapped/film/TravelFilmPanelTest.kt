package io.tripventory.compose.wrapped.film

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmHighlightKind
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.compose.globe.GlobeLook
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.LocalGlobeLook
import io.tripventory.shared.domain.wrapped.TravelFilmLook
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmQuality
import io.tripventory.shared.domain.wrapped.TravelFilmTheme
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class TravelFilmPanelTest {
    @BeforeTest fun start() = registerSkikoComposeImplementation()
    @AfterTest fun stop() = clearSkikoComposeImplementation()

    private val history = TravelFilmHistory(mapOf(2026 to TravelFilmFixture.year), undated = 2)

    private class Panel(val scene: ImageComposeScene) {
        private var time = 0L
        fun nodes(): List<SemanticsNode> {
            fun SemanticsNode.all(): List<SemanticsNode> = listOf(this) + children.flatMap { it.all() }
            return scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.all() }
        }
        fun find(tag: String) = nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
        fun frames(n: Int) = repeat(n) { time += 16_666_667; scene.render(time).close(); Thread.sleep(2) }
        fun until(tag: String): SemanticsNode {
            repeat(400) { find(tag)?.let { return it }; frames(1); Thread.sleep(10) }
            error("$tag never appeared")
        }
        fun click(tag: String) { assertNotNull(until(tag).config.getOrNull(SemanticsActions.OnClick), tag).action!!.invoke(); frames(3) }
        fun texts(tag: String) = until(tag).config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }
        fun save(name: String) {
            val dir = System.getenv("TRIPVENTORY_FILM_STILLS")?.takeIf { it.isNotBlank() }?.let(::File) ?: return
            dir.mkdirs()
            scene.render(time).use { image -> File(dir, "panel-$name.png").writeBytes(checkNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes) }
        }
    }

    private fun panel(width: Int, height: Int, history: TravelFilmHistory? = this.history, year: Int? = 2026, scale: Float = 1f, locale: String = "pl", look: GlobeLook? = null, autoplay: Boolean = false,
                      save: (String, ByteArray) -> Boolean = { _, _ -> true }, check: Panel.() -> Unit) {
        val density = Density(1f, scale)
        val scene = ImageComposeScene(width, height, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides UiStrings(UiLanguages.fromTag(locale)), LocalMotionAppInForeground provides true, LocalGlobeLook provides look) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            TravelFilmPanel(history, year, periods = { Text("2026") }, saveFilmFile = save, autoplay = autoplay)
                        }
                    }
                }
            }
        }
        try { Panel(scene).check() } finally { scene.close() }
    }

    @Test
    fun theFilmPlaysPausesAndCanBeScrubbed() = panel(360, 2400) {
        until("travel-film-preview")
        assertEquals("Loty: 23 · Promy: 2 · Długość: 0:25", texts("travel-film-summary"))
        assertNull(find("travel-film-pause"), "Nothing starts by itself.")
        frames(5)
        assertEquals("0:00 / 0:25", texts("travel-film-counter"))
        click("travel-film-play")
        frames(90)
        until("travel-film-pause")
        val before = texts("travel-film-counter")
        assertTrue(before != "0:00 / 0:25", before)
        click("travel-film-pause")
        frames(70)
        assertEquals(before, texts("travel-film-counter"))
        checkNotNull(until("travel-film-scrub").config.getOrNull(SemanticsActions.SetProgress)).action!!.invoke(1_200f)
        frames(3)
        assertEquals("0:20 / 0:25", texts("travel-film-counter"))
        val spoken = until("travel-film-preview").config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
        assertTrue("km" in spoken && "/25" in spoken, spoken)
        assertNotNull(find("travel-film-note-incomplete"), "Missing data is never folded away.")
        save("phone")
        click("travel-film-about")
        for (note in listOf("privacy", "order", "ferry", "routes")) assertNotNull(find("travel-film-note-$note"), note)
        assertNull(find("travel-film-note-pace"))
        assertNotNull(find("travel-film-history-note"))
        assertNotNull(find("travel-film-save-file"), "Everyone can save the film file, also on a phone.")
        save("phone-about")
    }

    @Test
    fun theSavedFileCarriesTheChosenQuality() {
        var saved: Pair<String, TravelFilmFile>? = null
        panel(1280, 1100, save = { name, bytes -> saved = name to assertNotNull(TravelFilmFile.decode(bytes.decodeToString())); true }) {
            click("travel-film-save-file")
            assertEquals(TravelFilmOutput(), saved?.second?.output)
            for (chip in listOf("travel-film-4k", "travel-film-30", "travel-film-blur", "travel-film-save-file")) click(chip)
            assertEquals("tripventory-travel-film-2026.json", saved?.first)
            assertEquals(TravelFilmOutput(quality = TravelFilmQuality.ULTRA_HD, fps = 30, motionBlur = false), saved?.second?.output)
            assertEquals(TravelFilmFixture.year, saved?.second?.film)
            assertEquals("Zapisano plik filmu. Wideo jeszcze nie powstało.", texts("travel-film-export-result"))
            for (chip in listOf("travel-film-2k", "travel-film-save-file")) click(chip)
            assertEquals("1440x2560", saved?.second?.output?.profile?.let { "${it.width}x${it.height}" })
            checkNotNull(until("travel-film-scrub").config.getOrNull(SemanticsActions.SetProgress)).action!!.invoke(870f)
            frames(3)
            save("wide")
        }
    }

    @Test
    fun onlyAValidInstagramNameReachesTheFile() {
        var saved: TravelFilmFile? = null
        panel(1280, 1200, save = { _, bytes -> saved = assertNotNull(TravelFilmFile.decode(bytes.decodeToString())); true }) {
            fun type(text: String) { checkNotNull(until("travel-film-signature").config.getOrNull(SemanticsActions.SetText)).action!!.invoke(androidx.compose.ui.text.AnnotatedString(text)); frames(3) }
            click("travel-film-save-file")
            assertNull(saved?.signature)
            type("@some.traveller")
            click("travel-film-save-file")
            assertEquals("some.traveller", saved?.signature)
            type("not a name")
            click("travel-film-save-file")
            assertNull(saved?.signature)
        }
    }

    @Test
    fun theLookBelongsToThePersonAndReachesTheFile() {
        var saved: Pair<String, TravelFilmFile>? = null
        val look = GlobeLook()
        val save = { name: String, bytes: ByteArray -> saved = name to assertNotNull(TravelFilmFile.decode(bytes.decodeToString())); true }
        panel(1280, 1300, TravelFilmFixture.history, look = look, save = save) {
            assertTrue(isSelected("travel-film-theme-night"), "The night is the usual look.")
            click("travel-film-theme-day")
            click("travel-film-flags")
            click("travel-film-save-file")
            assertEquals("tripventory-travel-film-2026-day.json", saved?.first)
            assertEquals(TravelFilmLook(TravelFilmTheme.DAY, flags = true), saved?.second?.look)
            click("travel-film-highlight-top_airport")
            assertTrue(isSelected("travel-film-theme-day") && isSelected("travel-film-flags"), "Another story keeps the look.")
            save("day")
        }
        assertEquals(GlobeStyle.DAY to true, look.style to look.flags, "Other globes of the app follow it.")
        look.style = GlobeStyle.ATLAS
        panel(1280, 1300, look = look) { assertTrue(isSelected("travel-film-theme-night"), "A globe without a stage leaves the film in its night.") }
    }

    private fun Panel.isSelected(tag: String) = until(tag).config.getOrNull(SemanticsProperties.Selected) == true || until(tag).children.any { it.config.getOrNull(SemanticsProperties.Selected) == true }

    @Test
    fun aHighlightReplacesTheFilmAndKeepsTheChoices() {
        var saved: Pair<String, TravelFilmFile>? = null
        val history = TravelFilmFixture.history
        panel(1280, 1200, history, save = { name, bytes -> saved = name to assertNotNull(TravelFilmFile.decode(bytes.decodeToString())); true }) {
            assertTrue(isSelected("travel-film-highlight-year"), "The film of the whole year stays the first one.")
            assertNull(find("travel-film-pause"))
            assertNull(find("travel-film-highlight-distance"), "One flight has no distance, so there is no total to tell.")
            for (chip in listOf("travel-film-4k", "travel-film-30", "travel-film-safe-zone", "travel-film-save-file")) click(chip)
            until("travel-film-export-result")
            click("travel-film-highlight-longest_flight")
            until("travel-film-pause")
            assertNull(find("travel-film-export-result"), "The message belonged to the previous film.")
            assertTrue(isSelected("travel-film-highlight-longest_flight") && isSelected("travel-film-safe-zone"))
            assertTrue(assertNotNull(texts("travel-film-summary")).startsWith("Loty: 1 · "), texts("travel-film-summary"))
            val spoken = until("travel-film-preview").config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
            assertTrue("Mój najdłuższy lot" in spoken && "12 970 km" in spoken.replace('\u00a0', ' ').replace('\u202f', ' '), spoken)
            click("travel-film-save-file")
            assertEquals("tripventory-longest-flight-jfk-hkg-2026.json", saved?.first)
            assertEquals(history.highlights.getValue(2026).first { it.highlight?.kind == TravelFilmHighlightKind.LONGEST_FLIGHT }, saved?.second?.film)
            assertEquals(TravelFilmOutput(quality = TravelFilmQuality.ULTRA_HD, fps = 30), saved?.second?.output)
            // Hurried choices: only the last one counts.
            for (kind in listOf("new_places", "peak_month", "longest_flight", "peak_month")) {
                assertNotNull(until("travel-film-highlight-$kind").config.getOrNull(SemanticsActions.OnClick)).action!!.invoke()
            }
            frames(5)
            click("travel-film-save-file")
            assertEquals("tripventory-peak-month-2026-11.json", saved?.first)
            click("travel-film-highlight-year")
            click("travel-film-save-file")
            assertEquals(TravelFilmFixture.year, saved?.second?.film)
            save("highlights-wide")
        }
    }

    @Test
    fun theFilmOfOneFlightStartsByItselfAndHasNoSelector() {
        var saved: Pair<String, TravelFilmFile>? = null
        val film = TravelFilmFixture.single(TravelFilmFixture.WAW, TravelFilmFixture.HND)
        val save = { name: String, bytes: ByteArray -> saved = name to assertNotNull(TravelFilmFile.decode(bytes.decodeToString())); true }
        panel(1280, 1200, TravelFilmHistory(mapOf(2026 to film)), autoplay = true, save = save) {
            until("travel-film-pause")
            assertNull(find("travel-film-highlights"))
            click("travel-film-save-file")
            assertEquals("tripventory-flight-waw-hnd-2026-07-14.json" to film, saved?.first to saved?.second?.film)
            save("flight")
        }
    }

    @Test
    fun reducedMotionDoesNotStartAHighlight() = panel(360, 2400, TravelFilmFixture.history) {
        click("travel-film-reduced")
        click("travel-film-highlight-longest_flight")
        frames(10)
        assertNull(find("travel-film-pause"))
        assertTrue(isSelected("travel-film-reduced"))
        save("highlights-phone")
    }

    @Test
    fun aYearWithoutHighlightsHasNoSelector() {
        panel(360, 2400) { until("travel-film-preview"); assertNull(find("travel-film-highlights")) }
        panel(360, 2400, TravelFilmFixture.history.copy(highlights = emptyMap())) { until("travel-film-preview"); assertNull(find("travel-film-highlights")) }
    }

    @Test
    fun missingDataIsExplainedInsteadOfDrawn() {
        panel(360, 640, year = null) { assertEquals("Wybierz rok, aby zobaczyć wszystkie jego podróże na globie.", texts("travel-film-empty")) }
        panel(360, 640, year = 2020) { assertEquals("Brak ukończonych lotów, promów, przejazdów autem lub motocyklem i lotów helikopterem w roku 2020.", texts("travel-film-empty")) }
        panel(360, 640, history = null) { until("travel-film-history-note") }
        panel(360, 640, history = history.copy(routesAvailable = false)) {
            until("travel-film-no-routes")
            assertNull(find("travel-film-preview"), "No line may fall back to a way across closed airspace.")
        }
    }

    @Test
    fun largeTextFitsANarrowPhone() {
        for (locale in listOf("de", "pl")) for (highlight in listOf(null, "new_places")) panel(360, 5200, if (highlight == null) history else TravelFilmFixture.history, scale = 2f, locale = locale) {
            highlight?.let { click("travel-film-highlight-$it") }
            click("travel-film-about")
            frames(3)
            save("large-$locale-${highlight ?: "year"}")
            // The row of stories scrolls sideways, so its last names start outside the screen.
            fun SemanticsNode.inSelector(): Boolean = config.getOrNull(SemanticsProperties.TestTag) == "travel-film-highlights" || parent?.inSelector() == true
            for (node in nodes()) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                for (layout in layouts) {
                    // Buttons round their text width down by less than a pixel, which is not clipping.
                    val clipped = layout.didOverflowHeight || (0 until layout.lineCount).any { layout.getLineRight(it) > layout.size.width + 1 }
                    assertTrue(!clipped, "$locale: ${layout.layoutInput.text}")
                }
                assertTrue(node.inSelector() || node.boundsInRoot.right <= 360.5f, "$locale: ${node.config} leaves the screen")
            }
        }
    }
}
