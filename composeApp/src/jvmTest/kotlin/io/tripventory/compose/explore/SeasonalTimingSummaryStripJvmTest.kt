package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.TripTimingAdvisor
import io.tripventory.shared.experience.TripTimingPlace
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class SeasonalTimingSummaryStripJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun rendersNothingWhenAllPlacesLackExperienceSummaries() {
        val advice = TripTimingAdvisor.assess(
            places = listOf(
                TripTimingPlace("p1", "Place 1", null),
                TripTimingPlace("p2", "Place 2", ExperienceSummaryDto()),
            ),
            selectedMonth = 5,
        )
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 400, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(advice = advice, tagPrefix = "collection")
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            assertNull(findByTag(scene, "collection-timing-strip"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun rendersWarningsHighlightsAndUnknownCountAt200PercentScale() {
        fun summary(best: String, avoid: String) = ExperienceSummaryDto(
            bestMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(best)),
            avoidMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(avoid)),
        )

        val advice = TripTimingAdvisor.assess(
            places = listOf(
                TripTimingPlace("a", "Colosseum", summary("4-5", "7-8")),
                TripTimingPlace("b", "Death Valley", summary("11-3", "5-9")),
                TripTimingPlace("c", "Kyoto", summary("4", "5")),
                TripTimingPlace("d", "Mystery", null),
            ),
            visitMonths = setOf(4, 5),
        )
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 800, density = Density(1f, fontScale = 2f)) {
            TripventoryTheme {
                CompositionLocalProvider(
                    LocalUiStrings provides strings,
                    LocalDensity provides Density(1f, fontScale = 2f),
                ) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        SeasonalTimingSummaryStrip(
                            advice = advice,
                            tagPrefix = "collection",
                            selectedMonth = 5,
                            onSelectMonth = {},
                            partialScope = true,
                        )
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val strip = assertNotNull(findByTag(scene, "collection-timing-strip"))
            assertTrue(strip.boundsInRoot.width > 0f && strip.boundsInRoot.height > 0f)
            assertTrue(semanticText(strip).contains("shown places"))
            assertNotNull(findByTag(scene, "collection-timing-overlap"))
            assertNotNull(findByTag(scene, "collection-timing-avoid"))
            assertNotNull(findByTag(scene, "collection-timing-mixed"))
            assertNotNull(findByTag(scene, "collection-timing-peak"))
            assertNotNull(findByTag(scene, "collection-timing-unknown"))
        } finally {
            scene.close()
        }
    }

    @Test
    fun anyMonthLabelsUnavoidableTradeoffsAsCompromise() {
        fun summary(best: String, avoid: String) = ExperienceSummaryDto(
            bestMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(best)),
            avoidMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges(avoid)),
        )
        val advice = TripTimingAdvisor.assess(listOf(
            TripTimingPlace("a", "Place A", summary("4", "7")),
            TripTimingPlace("b", "Place B", summary("7", "4")),
        ))
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 400, density = Density(1f, fontScale = 2f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(advice = advice, tagPrefix = "collection")
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val overlap = assertNotNull(findByTag(scene, "collection-timing-overlap"))
            val rendered = semanticText(overlap)
            assertTrue(rendered.contains("Best compromise"))
            assertTrue(rendered.contains("Some places are best avoided then."))
        } finally {
            scene.close()
        }
    }

    @Test
    fun anyMonthResetRemainsReachableWhenSelectedMonthIsFarAlongRail() {
        val places = listOf(TripTimingPlace("a", "Place A", ExperienceSummaryDto(
            bestMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges("12")),
        )))
        var selected by mutableStateOf<Int?>(12)
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 800, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(
                        advice = TripTimingAdvisor.assess(places, selectedMonth = selected),
                        tagPrefix = "collection",
                        selectedMonth = selected,
                        onSelectMonth = { selected = it },
                    )
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val reset = assertNotNull(findByTag(scene, "collection-timing-month-all"))
            assertTrue(reset.boundsInRoot.width >= 48f)
            assertTrue(reset.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()
            assertNull(selected)
        } finally {
            scene.close()
        }
    }

    @Test
    fun selectedMonthDoesNotMoveAdjacentKeyboardTargets() {
        val places = listOf(TripTimingPlace("a", "Place A", ExperienceSummaryDto(
            bestMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges("4-5")),
        )))
        var selected by mutableStateOf<Int?>(4)
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 1200, height = 800, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(
                        advice = TripTimingAdvisor.assess(places, selectedMonth = selected),
                        tagPrefix = "collection",
                        selectedMonth = selected,
                        onSelectMonth = { selected = it },
                    )
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            fun month(index: Int) = assertNotNull(findByTag(scene, "collection-timing-month-$index"))
            fun bounds() = (4..6).map { month(it).boundsInRoot }
            val before = bounds()
            assertEquals(true, month(4).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(false, month(5).config.getOrNull(SemanticsProperties.Selected))
            assertTrue(month(5).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()
            assertEquals(5, selected)
            assertEquals(false, month(4).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(true, month(5).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(before, bounds(), "Selecting May must not shift the neighboring keyboard targets")
            assertTrue(month(6).config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(128_000_000L).close()
            scene.render(160_000_000L).close()
            assertEquals(6, selected)
            assertEquals(false, month(5).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(true, month(6).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(before, bounds())
            val reset = assertNotNull(findByTag(scene, "collection-timing-month-all"))
            assertTrue(reset.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(192_000_000L).close()
            scene.render(224_000_000L).close()
            assertNull(selected)
            assertEquals(false, month(6).config.getOrNull(SemanticsProperties.Selected))
            assertEquals(true, assertNotNull(findByTag(scene, "collection-timing-month-all")).config.getOrNull(SemanticsProperties.Selected))
        } finally {
            scene.close()
        }
    }

    @Test
    fun capsLongPlaceListsButAllowsViewingEveryAvoidWarning() {
        val avoidSummary = ExperienceSummaryDto(
            bestMonthsMask = 0,
            avoidMonthsMask = MonthWindow.toBitmask(MonthWindow.parseRanges("7")),
        )
        val places = (1..7).map { index -> TripTimingPlace("p$index", "Place $index", avoidSummary) }
        val advice = TripTimingAdvisor.assess(places, selectedMonth = 7)
        val strings = UiStrings(UiLanguages.fromTag("en"))
        val scene = ImageComposeScene(width = 390, height = 400, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(advice = advice, tagPrefix = "collection")
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val avoidNode = assertNotNull(findByTag(scene, "collection-timing-avoid"))
            val text = semanticText(avoidNode)
            assertTrue(text.contains("Place 1, Place 2, Place 3, Place 4, Place 5 +2"))
            val disclosure = assertNotNull(findByTag(scene, "collection-timing-avoid-all"))
            assertNull(findByTag(scene, "collection-timing-avoid-all-content"))
            assertTrue(disclosure.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            scene.render(64_000_000L).close()
            scene.render(96_000_000L).close()
            val expanded = assertNotNull(findByTag(scene, "collection-timing-avoid-all-content"))
            assertTrue(semanticText(expanded).contains("Place 6"))
            assertTrue(semanticText(expanded).contains("Place 7"))
        } finally {
            scene.close()
        }

        val anyMonthAdvice = TripTimingAdvisor.assess(places, selectedMonth = null)
        val emptyScene = ImageComposeScene(width = 390, height = 400, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides strings) {
                    SeasonalTimingSummaryStrip(advice = anyMonthAdvice, tagPrefix = "collection")
                }
            }
        }
        try {
            emptyScene.render(0L).close()
            emptyScene.render(32_000_000L).close()
            assertNull(findByTag(emptyScene, "collection-timing-strip"))
        } finally {
            emptyScene.close()
        }
    }

    private fun semanticText(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { semanticText(it) }).trim()

    private fun findByTag(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { findByTag(it.unmergedRootSemanticsNode, tag) }

    private fun findByTag(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        for (child in node.children) {
            findByTag(child, tag)?.let { return it }
        }
        return null
    }
}
