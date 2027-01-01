package io.tripventory.compose

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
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
import io.tripventory.shared.api.TravelAnalyticsContinentsDto
import io.tripventory.shared.api.TravelAnalyticsCoverageDto
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.api.TravelAnalyticsFlightsDto
import io.tripventory.shared.api.TravelAnalyticsKindDto
import io.tripventory.shared.api.TravelAnalyticsPeriodDto
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class OverviewPeriodLayoutJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun teardown() = clearSkikoComposeImplementation()

    @Test
    fun rangeControlsAndSummaryRemainReadableAtDoubleTextSize() = runBlocking {
        for (language in UiLanguages.supported) {
            UiStrings.ensureLoaded(language)
            verifyPhone(UiStrings(language))
        }
    }

    private fun verifyPhone(strings: UiStrings) {
        val period = requireNotNull(OverviewPeriod.range("2025-09-11", "2026-12-29"))
        val name = overviewPeriodName(strings, period)
        val coverage = TravelAnalyticsCoverageDto("COMPLETE", 0)
        val figures = TravelAnalyticsDto(
            period = TravelAnalyticsPeriodDto("RANGE", period.from.toString(), period.to.toString()),
            kinds = listOf("COUNTRY", "AIRPORT", "CITY", "UNESCO", "SIGHT").map {
                TravelAnalyticsKindDto(it, inPeriod = 14, new = 9, revisited = 5, firstUnknown = 0, possible = 2, undatedOnly = 0)
            },
            continents = TravelAnalyticsContinentsDto(3, 1),
            flights = TravelAnalyticsFlightsDto(23, 1, 0, 0, 0, 48000, coverage, 3600, coverage, 0),
        )
        val density = Density(1f, 2f)
        val scroll = ScrollState(0)
        val selections = mutableListOf<OverviewPeriod>()
        val scene = ImageComposeScene(320, 720, density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    Column(Modifier.verticalScroll(scroll).padding(horizontal = 16.dp)) {
                        OverviewPeriodSelector(period, 2026, emptyList(), { selections += it },
                            Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                        OverviewPeriodHeadline(figures, lifetime = false, modifier = Modifier.padding(horizontal = 14.dp))
                        OverviewPeriodTiles(figures, period, name, lifetime = false, modifier = Modifier.padding(horizontal = 14.dp))
                    }
                }
            }
        }
        try {
            var time = 0L
            fun settle() = repeat(3) { scene.render(time).close(); time += 64_000_000L }
            settle()
            fun node(tag: String) = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
                .single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
            val tags = listOf("overview-stats-year-2026", "overview-stats-year-2025", "overview-stats-year-all",
                "overview-period-more", "overview-period-clear")
            val controls = tags.map { node(it) }
            for ((index, control) in controls.withIndex()) {
                val box = control.touchBoundsInRoot
                assertTrue(box.width >= 48 && box.height >= 48 && box.left >= 16 && box.right <= 304 &&
                    box.top >= 0 && box.bottom <= 720, "Clipped control ${tags[index]} in $name: $box")
                assertTrue(controls.take(index).none { it.touchBoundsInRoot.overlaps(box) }, "Overlapping controls in $name")
                if (tags[index] == "overview-period-clear") {
                    val description = strings.text(UiTextWorld.OVERVIEW_PERIOD_CLEAR)
                    assertTrue(control.subtree().any { description in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                } else assertReadable(control)
            }
            assertTrue(node("overview-period-more").config[SemanticsProperties.Selected])
            val headline = node("overview-period-headline")
            assertTrue(controls.all { it.touchBoundsInRoot.bottom <= headline.boundsInRoot.top })
            assertReadable(headline)
            for (tag in listOf("flights", "airports", "cities", "unesco", "sights")) {
                val tile = node("overview-stats-$tag")
                scroll.dispatchRawDelta(tile.positionInRoot.y)
                settle()
                val box = tile.boundsInRoot
                assertTrue(box.width >= 259 && box.height >= tile.size.height - 1 && box.left >= 16 && box.right <= 304,
                    "Clipped or crowded $tag in $name: $box")
                assertTrue(tile.config[SemanticsProperties.ContentDescription].single().contains(name))
            }
            scroll.dispatchRawDelta(-scroll.value.toFloat())
            settle()
            for (tag in listOf("overview-stats-year-2025", "overview-period-clear")) {
                val center = node(tag).boundsInRoot.center
                scene.sendPointerEvent(PointerEventType.Press, center, type = PointerType.Touch)
                scene.sendPointerEvent(PointerEventType.Release, center, type = PointerType.Touch)
                settle()
            }
            assertEquals(listOf<OverviewPeriod>(OverviewPeriod.Year(2025), OverviewPeriod.AllTime), selections)
        } finally { scene.close() }
    }

    private fun assertReadable(node: SemanticsNode) {
        val labels = node.subtree().filter { it.config.getOrNull(SemanticsProperties.Text) != null }
        assertTrue(labels.isNotEmpty())
        for (leaf in labels) {
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(leaf.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
            val layout = layouts.single()
            val box = leaf.boundsInRoot
            // Skia reports the paragraph's full constraint width even for a short chip
            // wrapped to its text. Check the actual lines against the visible node.
            val complete = (0 until layout.lineCount).all { line ->
                !layout.isLineEllipsized(line) && layout.getLineLeft(line) >= -1f &&
                    layout.getLineRight(line) <= box.width + 1f
            }
            assertTrue(complete && !layout.didOverflowHeight &&
                box.width >= leaf.size.width - 1 && box.height >= leaf.size.height - 1,
                "Clipped '${layout.layoutInput.text.text}' at 200%: $box / ${leaf.size}")
        }
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.subtree() }
}
