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
import io.tripventory.shared.domain.wrapped.TravelFilmHistory
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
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

    private fun panel(width: Int, height: Int, history: TravelFilmHistory? = this.history, year: Int? = 2026, scale: Float = 1f, locale: String = "pl",
                      save: ((String, ByteArray) -> Boolean)? = null, check: Panel.() -> Unit) {
        val density = Density(1f, scale)
        val scene = ImageComposeScene(width, height, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides UiStrings(UiLanguages.fromTag(locale)), LocalMotionAppInForeground provides true) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        Box(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
                            TravelFilmPanel(history, year, periods = { Text("2026") }, saveFilmFile = save)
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
        assertEquals("Loty: 23 · Promy: 2 · Długość: 0:24", texts("travel-film-summary"))
        assertNull(find("travel-film-pause"), "Nothing starts by itself.")
        frames(5)
        assertEquals("0:00 / 0:24", texts("travel-film-counter"))
        click("travel-film-play")
        frames(90)
        until("travel-film-pause")
        val before = texts("travel-film-counter")
        assertTrue(before != "0:00 / 0:24", before)
        click("travel-film-pause")
        frames(70)
        assertEquals(before, texts("travel-film-counter"))
        checkNotNull(until("travel-film-scrub").config.getOrNull(SemanticsActions.SetProgress)).action!!.invoke(1_200f)
        frames(3)
        assertEquals("0:20 / 0:24", texts("travel-film-counter"))
        val spoken = until("travel-film-preview").config.getOrNull(SemanticsProperties.ContentDescription)!!.joinToString()
        assertTrue("km" in spoken && "/25" in spoken, spoken)
        assertNotNull(find("travel-film-note-incomplete"), "Missing data is never folded away.")
        save("phone")
        click("travel-film-about")
        for (note in listOf("privacy", "order", "ferry", "routes")) assertNotNull(find("travel-film-note-$note"), note)
        assertNull(find("travel-film-note-pace"))
        assertNotNull(find("travel-film-history-note"))
        assertNotNull(find("travel-film-no-export"), "The missing export is said out loud.")
        assertNull(find("travel-film-save-file"))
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
            assertEquals(TravelFilmOutput(ultraHd = true, fps = 30, motionBlur = false), saved?.second?.output)
            assertEquals(TravelFilmFixture.year, saved?.second?.film)
            assertEquals("Zapisano plik filmu. Wideo jeszcze nie powstało.", texts("travel-film-export-result"))
            checkNotNull(until("travel-film-scrub").config.getOrNull(SemanticsActions.SetProgress)).action!!.invoke(870f)
            frames(3)
            save("wide")
        }
    }

    @Test
    fun missingDataIsExplainedInsteadOfDrawn() {
        panel(360, 640, year = null) { assertEquals("Wybierz rok, aby zobaczyć wszystkie loty i promy na globie.", texts("travel-film-empty")) }
        panel(360, 640, year = 2020) { assertEquals("Brak ukończonych lotów i promów w roku 2020.", texts("travel-film-empty")) }
        panel(360, 640, history = null) { until("travel-film-history-note") }
        panel(360, 640, history = history.copy(routesAvailable = false)) {
            until("travel-film-no-routes")
            assertNull(find("travel-film-preview"), "No line may fall back to a way across closed airspace.")
        }
    }

    @Test
    fun largeTextFitsANarrowPhone() {
        for (locale in listOf("de", "pl")) panel(360, 4200, scale = 2f, locale = locale, save = { _, _ -> true }) {
            click("travel-film-about")
            frames(3)
            save("large-$locale")
            for (node in nodes()) {
                val layouts = mutableListOf<TextLayoutResult>()
                node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                for (layout in layouts) {
                    // Buttons round their text width down by less than a pixel, which is not clipping.
                    val clipped = layout.didOverflowHeight || (0 until layout.lineCount).any { layout.getLineRight(it) > layout.size.width + 1 }
                    assertTrue(!clipped, "$locale: ${layout.layoutInput.text}")
                }
                assertTrue(node.boundsInRoot.right <= 360.5f, "$locale: ${node.config} leaves the screen")
            }
        }
    }
}
