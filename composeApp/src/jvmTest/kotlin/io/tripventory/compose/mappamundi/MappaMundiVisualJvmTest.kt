package io.tripventory.compose.mappamundi

import androidx.compose.foundation.background
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.MutableFloatState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.shared.api.OverviewStatsCountryDto
import io.tripventory.shared.mappamundi.MappaMundiTotals
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.assertNotNull
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertNotSame

/** Renders the real map through Skia. Set `MAPPA_RENDER_DIR` to keep the frames as PNG files. */
class MappaMundiVisualJvmTest {
    private val renderDir = System.getenv("MAPPA_RENDER_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).apply { mkdirs() } }

    private companion object { var world: MappaWorld? = null }

    private fun country(name: String, iso2: String, iso3: String, continent: String, visits: Int, visitors: Long) =
        OverviewStatsCountryDto(name = name, isoAlpha2 = iso2, isoAlpha3 = iso3, mapKey = iso3, annualVisitors = visitors,
            mappa = MappaMundiTotals(visits, visits, visits, visits * 4 % 17 + 1, visits % 5, 2004 + (name.length * 7 + visits) % 18, continent))

    private val few = listOf(
        country("Italy", "IT", "ITA", "EU", 3, 40_000_000), country("Japan", "JP", "JPN", "AS", 2, 25_000_000),
        country("Australia", "AU", "AUS", "OC", 1, 9_000_000), country("Brazil", "BR", "BRA", "SA", 1, 6_000_000),
        country("Canada", "CA", "CAN", "NA", 1, 22_000_000), country("Germany", "DE", "DEU", "EU", 1, 39_000_000),
        country("South Africa", "ZA", "ZAF", "AF", 1, 10_000_000),
    )
    private val many = few + listOf(
        country("Poland", "PL", "POL", "EU", 9, 19_000_000), country("France", "FR", "FRA", "EU", 6, 90_000_000),
        country("Spain", "ES", "ESP", "EU", 5, 80_000_000), country("Iceland", "IS", "ISL", "EU", 2, 2_000_000),
        country("Norway", "NO", "NOR", "EU", 2, 6_000_000), country("United States", "US", "USA", "NA", 6, 79_000_000),
        country("Mexico", "MX", "MEX", "NA", 2, 45_000_000), country("Peru", "PE", "PER", "SA", 2, 4_000_000),
        country("Bhutan", "BT", "BTN", "AS", 1, 100_000), country("Tuvalu", "TV", "TUV", "OC", 1, 3_000),
        country("New Zealand", "NZ", "NZL", "OC", 3, 3_900_000), country("Kenya", "KE", "KEN", "AF", 2, 2_000_000),
        country("Morocco", "MA", "MAR", "AF", 3, 13_000_000), country("Egypt", "EG", "EGY", "AF", 2, 13_000_000),
        country("India", "IN", "IND", "AS", 3, 17_000_000), country("Thailand", "TH", "THA", "AS", 4, 39_000_000),
        country("Indonesia", "ID", "IDN", "AS", 2, 16_000_000), country("Greece", "GR", "GRC", "EU", 4, 31_000_000),
        country("United Kingdom", "GB", "GBR", "EU", 4, 39_000_000),
    )

    private fun render(name: String, width: Int, height: Int, countries: List<OverviewStatsCountryDto>,
        language: String = "en", fontScale: Float = 1f, at: Long = 2_100, mode: MappaMode = MappaMode.ATLAS): Int = runBlocking {
        val tag = UiLanguages.fromTag(language)
        UiStrings.ensureLoaded(tag)
        val world = world ?: projectWorld(WorldMapData.ensureLoaded()).also { world = it }
        val density = 2f
        val scene = ImageComposeScene((width * density).toInt(), (height * density).toInt(), Density(density, fontScale)) {
            CompositionLocalProvider(LocalUiStrings provides UiStrings(tag)) {
                TripventoryTheme {
                    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        MappaEntry {}
                        MappaContent(countries, world, mode)
                    }
                }
            }
        }
        try {
            var image = scene.render(0)
            for (millis in 50..at step 50) image = scene.render(millis * 1_000_000)
            val bytes = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
            renderDir?.let { File(it, "$name.png").writeBytes(bytes) }
            bytes.contentHashCode()
        } finally {
            scene.close()
        }
    }

    @Test
    fun zeroGlobeRoofsAndMicrostatePinsAreHollow() {
        @OptIn(InternalComposeUiApi::class)
        registerSkikoComposeImplementation()
        fun renderRoof(height: Float, targetPositive: Boolean) = ImageBitmap(64, 64).also { bitmap ->
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(64f, 64f)) {
                drawRect(Color.Black)
                val roof = Path().apply { addRect(Rect(8f, 8f, 32f, 32f)) }
                drawGlobeRoof(roof, Color.Red, Color.White, height, targetPositive, 1f, 1f, 2f, Offset(48f, 48f), 8f)
            }
        }.toPixelMap()
        val memory = HeightMemory()
        memory.next(mapOf("country" to 0f))
        memory.fresh = false
        val zero = renderRoof(memory.at("country", 1f), targetPositive = false)
        assertEquals(Color.Black, zero[20, 20], "Zero country must not fill its interior")
        assertEquals(Color.Black, zero[48, 48], "Zero microstate must not fill its pin")
        assertEquals(Color.White, zero[8, 20], "The zero country still has a visible outline")
        assertEquals(Color.White, zero[48, 40], "The zero microstate still has a visible ring")
        // The measure change reuses the same story/height blend. At its first
        // flat frame an incoming positive target is filled without extrusion.
        fun assertFilled(height: Float, targetPositive: Boolean) {
            val positive = renderRoof(height, targetPositive)
            assertEquals(Color.Red, positive[20, 20])
            assertEquals(Color.Red, positive[48, 48])
        }
        memory.next(mapOf("country" to 0.1f))
        assertEquals(0f, memory.at("country", 0f))
        assertFilled(memory.at("country", 0f), targetPositive = true)
        assertFilled(memory.at("country", 1f), targetPositive = true)
        // The same memory blends an outgoing positive target down, without reset.
        memory.next(mapOf("country" to 0f))
        assertTrue(memory.at("country", 0.5f) > 0f)
        assertFilled(memory.at("country", 0.5f), targetPositive = false)
        assertEquals(0f, memory.at("country", 1f))
        val settled = renderRoof(memory.at("country", 1f), targetPositive = false)
        assertEquals(zero[20, 20], settled[20, 20])
        assertEquals(zero[48, 48], settled[48, 48])
    }

    @Test
    fun sameCountriesUseCorrectedFirstYearWithoutReplayingOnMeasureChange() {
        fun mark(key: String, year: Int?) = MappaMark(
            OverviewStatsCountryDto(name = key, mapKey = key, mappa = MappaMundiTotals(1, 1, 0, 0, 0, year, null)),
            Offset.Zero, Offset.Zero, 0.1f,
        )
        val countries = mutableStateOf(listOf(mark("A", 2010), mark("B", 2020)))
        val owner = mutableStateOf(Any())
        val reduced = mutableStateOf(false)
        var composed: GlobeStory? = null
        var composedClock: MutableFloatState? = null
        val scene = ImageComposeScene(32, 32, Density(1f)) {
            val story = rememberGlobeStory(countries.value)
            composed = story
            composedClock = rememberGlobeClock(owner.value, story, reduced.value)
        }
        try {
            scene.render(0).close()
            val original = checkNotNull(composed)
            assertEquals("A", original.current(0f)?.country?.key)
            val originalClock = checkNotNull(composedClock)
            originalClock.floatValue = 500f
            // Measure changes alter the mark geometry but not chronology.
            countries.value = countries.value.map { it.copy(radius = it.radius * 2f) }
            scene.render(32_000_000L).close()
            assertSame(original, composed)
            assertSame(originalClock, composedClock)
            assertEquals(500f, checkNotNull(composedClock).floatValue)
            countries.value = listOf(mark("A", 2010), mark("B", 2000))
            scene.render(64_000_000L).close()
            val corrected = checkNotNull(composed)
            assertNotSame(original, corrected)
            assertEquals(listOf("B", "A"), corrected.order.map { it.country.key })
            assertSame(originalClock, composedClock)
            assertEquals(500f, checkNotNull(composedClock).floatValue)
            assertEquals(2000, corrected.current(checkNotNull(composedClock).floatValue)?.country?.mappa?.firstYear)
            assertTrue(corrected.rise("B", 500f) > corrected.rise("A", 500f))
            // A new membership/world owner retains the original clock reset behavior.
            owner.value = Any()
            scene.render(96_000_000L).close()
            assertNotSame(originalClock, composedClock)
            assertEquals(0f, checkNotNull(composedClock).floatValue)
            // A new reduced-motion globe starts at the completed chronology.
            owner.value = Any()
            reduced.value = true
            scene.render(128_000_000L).close()
            assertEquals(corrected.length, checkNotNull(composedClock).floatValue)
        } finally {
            scene.close()
        }
    }

    @Test
    fun floatingCaptionUsesTheRealViewportAtEveryEdgeAndMaySimplify() {
        val viewport = Size(320f, 200f)
        // The entire country may extend beyond the canvas while zooming. A
        // two-line caption by the lower edge must not paint its last line cut off.
        val nearBottom = Offset(160f, 188f)
        assertTrue(!floatingCaptionFits(nearBottom, 55f, 48f, 30f, viewport))
        assertTrue(floatingCaptionFits(nearBottom, 55f, 42f, 16f, viewport))
        assertTrue(!floatingCaptionFits(Offset(160f, 10f), 55f, 42f, 22f, viewport))
        assertTrue(!floatingCaptionFits(Offset(12f, 100f), 55f, 26f, 14f, viewport))
        assertTrue(!floatingCaptionFits(Offset(308f, 100f), 55f, 26f, 14f, viewport))
        assertTrue(floatingCaptionFits(Offset(160f, 100f), 55f, 48f, 30f, viewport))
        assertTrue(!floatingCaptionFits(Offset(160f, 100f), 12f, 48f, 30f, viewport))
    }

    @Test
    fun bubbleCaptionPrefersReadableNameWithoutRemovingTheEntryFade() {
        data class Caption(val text: String, val alpha: Float)
        val rich = Caption("Italy / 3 days", 0.24f)
        val readable = Caption("Italy", 1f)
        val small = Caption("small Italy", 1f)
        var requested = 0
        fun choose(settled: Float, candidates: List<Caption?>) =
            preferredBubbleCaption(settled, { index -> requested++; candidates[index] }, { it.alpha })
        assertSame(readable, choose(1f, listOf(rich, readable, small, null)))
        assertEquals(2, requested, "Do not compute shorter layouts when a readable caption is found")
        val brightRich = rich.copy(alpha = 0.95f)
        requested = 0
        assertSame(brightRich, choose(1f, listOf(brightRich, readable, small, null)))
        assertEquals(1, requested)
        // At entry animation alpha 0.4, a geometry-perfect caption really
        // stays at 0.4; comparing to full opacity would suppress the fade.
        val entryRich = rich.copy(alpha = 0.39f)
        assertSame(entryRich, choose(0.4f, listOf(entryRich, readable.copy(alpha = 0.4f), small.copy(alpha = 0.4f), null)))
        val barelyFitting = readable.copy(alpha = 0.52f)
        assertSame(barelyFitting, choose(1f, listOf(rich, barelyFitting, null, null)))
        assertEquals(null, choose(1f, listOf(null, null, null, null)))
    }

    @Test
    fun medallionsLiftOffTheRealMapAndSettle() {
        val opening = render("phone-opening", 390, 844, few, at = 700)
        val settled = render("phone", 390, 844, few)
        assertTrue(opening != settled, "The opening frame must differ from the settled map")
        assertTrue(settled == render("phone-again", 390, 844, few, at = 2_400), "Nothing may move at rest")
    }

    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun entryReadinessReplacesTheDisabledNodeWithoutBypassingThePhysicalGate() = runBlocking<Unit> {
        registerSkikoComposeImplementation()
        val tag = UiLanguages.fromTag("en")
        UiStrings.ensureLoaded(tag)
        val enabled = mutableStateOf(false)
        var opened = 0
        val scene = ImageComposeScene(390, 240, Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(tag)) {
                    MappaEntry(enabled.value) { opened++ }
                }
            }
        }
        try {
            var clock = 0L
            fun frame() { scene.render(clock).close(); clock += 50_000_000L }
            fun entry() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                .single { it.config.getOrNull(SemanticsProperties.TestTag) == "overview-mappa" }
            fun tap() {
                val center = entry().boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Touch)
                frame(); frame()
            }
            frame()
            val disabledId = entry().id
            assertNotNull(entry().config.getOrNull(SemanticsProperties.Disabled))
            tap()
            assertEquals(0, opened)
            enabled.value = true
            frame(); frame()
            assertNotNull(entry().config.getOrNull(SemanticsActions.OnClick))
            assertEquals(null, entry().config.getOrNull(SemanticsProperties.Disabled))
            assertTrue(entry().id != disabledId, "A new enabled semantic node must replace the retired disabled control")
            tap()
            assertEquals(1, opened)
            enabled.value = false
            frame(); frame()
            assertNotNull(entry().config.getOrNull(SemanticsProperties.Disabled))
            tap()
            assertEquals(1, opened)
        } finally { scene.close() }
    }

    /** A tall render alone does not establish that the real 200% phone controls can be reached or operated. */
    @Test
    @OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
    fun largePolishTextKeepsControlsReadableAndCountrySelectionUsable() = runBlocking<Unit> {
        registerSkikoComposeImplementation()
        val tag = UiLanguages.fromTag("pl")
        UiStrings.ensureLoaded(tag)
        val mapped = world ?: projectWorld(WorldMapData.ensureLoaded()).also { world = it }
        val width = 390
        val height = 844
        val density = Density(1f, 2f)
        val scroll = ScrollState(0)
        val scene = ImageComposeScene(width, height, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(tag), LocalDensity provides density) {
                    // Same outer-scroll ownership as the actual Mappa route. A card
                    // must not need its own nested scroll at large text.
                    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        MappaContent(few, mapped)
                    }
                }
            }
        }
        try {
            var clock = 0L
            fun frame() { scene.render(clock).close(); clock += 50_000_000L }
            repeat(50) { frame() } // The real two-second map opening settles.
            fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            fun node(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            fun inside(rect: Rect) = rect.width > 0f && rect.height > 0f &&
                rect.left >= 0f && rect.top >= 0f && rect.right <= width && rect.bottom <= height
            fun complete(target: SemanticsNode): Boolean {
                val box = target.boundsInRoot
                val touch = target.touchBoundsInRoot
                return inside(box) && box.width + 1f >= target.size.width && box.height + 1f >= target.size.height &&
                    inside(touch) && touch.width >= 48f && touch.height >= 48f
            }
            // Deterministically visit every viewport band of the actual measured
            // scroll extent. This is a layout probe, not a simulated gesture or FPS claim.
            suspend fun reveal(tag: String): SemanticsNode {
                val current = node(tag)
                if (complete(current)) return current
                val max = scroll.maxValue
                check(max in 0 until Int.MAX_VALUE)
                for (offset in ((0..max step 160).toList() + max).distinct()) {
                    scroll.scrollTo(offset)
                    frame()
                    frame()
                    val target = node(tag)
                    if (complete(target)) return target
                }
                val last = node(tag)
                error("200% control cannot be fully reached: $tag bounds=${last.boundsInRoot} target=${last.touchBoundsInRoot}")
            }
            fun readable(target: SemanticsNode, expectedText: String) {
                val textNode = target.subtree().single {
                    it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == expectedText
                }
                val box = textNode.boundsInRoot
                assertTrue(inside(box) && box.width + 1f >= textNode.size.width &&
                    box.height + 1f >= textNode.size.height, "$expectedText is clipped: $box")
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(textNode.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true,
                    "$expectedText has no actual text layout")
                val layout = layouts.single()
                assertFalse(layout.hasVisualOverflow, "$expectedText overflows at 200%: ${layout.size}")
                assertTrue((0 until layout.lineCount).none { layout.isLineEllipsized(it) }, "$expectedText is ellipsized")
            }
            val pills = listOf("mappa-mode-atlas" to "Atlas", "mappa-mode-bubbles" to "Bąbelki",
                "mappa-mode-globe" to "Globus", "mappa-visits" to "Wizyty", "mappa-days" to "Dni",
                "mappa-discoveries" to "Odkrycia")
            for ((pill, text) in pills) {
                val target = reveal(pill)
                assertNotNull(target.config.getOrNull(SemanticsActions.OnClick))
                readable(target, text)
            }
            assertEquals(true, node("mappa-mode-atlas").config.getOrNull(SemanticsProperties.Selected))
            assertEquals(true, node("mappa-visits").config.getOrNull(SemanticsProperties.Selected))
            for (control in listOf("mappa-dots", "mappa-out", "mappa-fit", "mappa-in")) {
                assertNotNull(reveal(control).config.getOrNull(SemanticsActions.OnClick))
            }
            val expected = listOf("Italy, 3 wizyty, Powszechna")
            val circle = reveal("mappa-circle-ITA")
            assertEquals(expected, circle.config.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals(Role.Button, circle.config.getOrNull(SemanticsProperties.Role))
            assertNotNull(circle.config.getOrNull(SemanticsActions.OnClick))
            val row = reveal("mappa-row-ITA")
            assertEquals(expected, row.config.getOrNull(SemanticsProperties.ContentDescription))
            assertEquals(Role.Button, row.config.getOrNull(SemanticsProperties.Role))
            // Actual touch at the fully visible row, not a direct semantics callback.
            fun tap(target: SemanticsNode) {
                val center = target.boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Touch)
                frame()
                frame()
            }
            tap(row)
            assertEquals(true, node("mappa-row-ITA").config.getOrNull(SemanticsProperties.Selected))
            val close = reveal("overview-country-close")
            assertNotNull(close.config.getOrNull(SemanticsActions.OnClick))
            // The measure is a text node, not a touch target; reveal through its
            // actual parent scroll and assert its own complete layout.
            val measureTag = "mappa-country-measure"
            val max = scroll.maxValue
            var measured = false
            for (offset in ((0..max step 160).toList() + max).distinct()) {
                scroll.scrollTo(offset)
                frame()
                frame()
                val target = node(measureTag)
                val box = target.boundsInRoot
                if (inside(box) && box.width + 1f >= target.size.width && box.height + 1f >= target.size.height) {
                    readable(target, "3 wizyty od 2006 roku")
                    measured = true
                    break
                }
            }
            assertTrue(measured, "The selected country's exact count/year must be reachable at 200%")
            tap(reveal("overview-country-close"))
            assertTrue(nodes().none { it.config.getOrNull(SemanticsProperties.TestTag) == measureTag })
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }

    @Test
    fun rendersWideDenseEmptyAndLargeText() {
        render("wide", 1000, 800, few)
        render("wide-many", 1000, 800, many)
        render("phone-many", 390, 844, many)
        render("bubbles-phone", 390, 844, few, mode = MappaMode.BUBBLES)
        render("bubbles-wide-many", 1000, 800, many, mode = MappaMode.BUBBLES)
        render("globe-phone", 390, 844, many, at = 3_000, mode = MappaMode.GLOBE)
        render("globe-wide", 1000, 800, many, at = 11_000, mode = MappaMode.GLOBE)
        render("phone-empty", 390, 600, emptyList())
        render("phone-large-text", 390, 1400, few, language = "pl", fontScale = 2f)
    }
}
