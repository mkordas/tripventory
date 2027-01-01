package io.tripventory.compose

import androidx.compose.foundation.layout.padding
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
import kotlin.test.assertNotNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import io.tripventory.compose.explore.CalendarGrid
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class CalendarGridLayoutJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun teardown() = clearSkikoComposeImplementation()

    @Test
    fun weekdaysAndDaysStayOnOneLineInEveryLanguageOnANarrowPhoneAtDoubleText() = runBlocking {
        for (language in UiLanguages.supported) {
            UiStrings.ensureLoaded(language)
            val density = Density(1f, 2f)
            val scene = ImageComposeScene(320, 640, density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides UiStrings(language)) {
                        Box(Modifier.padding(horizontal = 24.dp)) {
                            CalendarGrid(2026, 8, LocalDate(2026, 8, 12), LocalDate(2026, 8, 19), { true }, { "$it" }, {})
                        }
                    }
                }
            }
            try {
                repeat(3) { scene.render(it * 64_000_000L).close() }
                val texts = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
                    .filter { it.config.getOrNull(SemanticsProperties.Text) != null }
                assertEquals(7 + 31, texts.size, language.code)
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree() }
                val scroll = assertNotNull(nodes.singleOrNull { it.config.getOrNull(SemanticsProperties.HorizontalScrollAxisRange) != null })
                val axis = scroll.config[SemanticsProperties.HorizontalScrollAxisRange]
                assertTrue(axis.maxValue() > 0f, "Full-size calendar must scroll on ${language.code}")
                assertNotNull(scroll.config.getOrNull(SemanticsActions.ScrollBy)?.action,
                    "Calendar must expose an accessibility scroll action on ${language.code}")
                val days = nodes.filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("2026-08-") == true }
                assertEquals(31, days.size)
                for (day in days) {
                    assertTrue(day.size.width >= 44 && day.size.height >= 48, "Small target ${day.config[SemanticsProperties.TestTag]}")
                }
                val numbers = mutableSetOf<Int>()
                for (node in texts) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true)
                    val layout = layouts.single()
                    val value = layout.layoutInput.text.text
                    value.toIntOrNull()?.let(numbers::add)
                    val text = "${language.code} '$value'"
                    assertEquals(1, layout.lineCount, "Wrapped $text")
                    // Skia can report a paragraph's constraint width as overflow even
                    // for a one-digit day that fits. Check the actual complete line
                    // within the intrinsic text/semantic node, not its clipped viewport
                    // bounds: off-screen columns are reached by horizontal scrolling.
                    val width = minOf(node.size.width, layout.size.width).toFloat()
                    val height = minOf(node.size.height, layout.size.height).toFloat()
                    val complete = layout.getLineEnd(0) == value.length &&
                        !layout.multiParagraph.didExceedMaxLines && !layout.isLineEllipsized(0)
                    assertTrue(complete && layout.getLineLeft(0) >= -1f &&
                        layout.getLineRight(0) <= width + 1f &&
                        layout.getLineTop(0) >= -1f && layout.getLineBottom(0) <= height + 1f,
                        "Clipped $text: node=${node.size}, layout=${layout.size}, " +
                            "paragraph=${layout.multiParagraph.width}×${layout.multiParagraph.height}, " +
                            "line=${listOf(layout.getLineLeft(0), layout.getLineTop(0), layout.getLineRight(0), layout.getLineBottom(0))}")
                }
                assertEquals((1..31).toSet(), numbers, "Every day is present on ${language.code}")
            } finally { scene.close() }
        }
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.subtree() }
}
