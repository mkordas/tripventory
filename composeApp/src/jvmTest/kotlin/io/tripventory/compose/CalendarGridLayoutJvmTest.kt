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
                for (node in texts) {
                    val layouts = mutableListOf<TextLayoutResult>()
                    node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
                    val layout = layouts.single()
                    val text = "${language.code} '${layout.layoutInput.text.text}'"
                    assertEquals(1, layout.lineCount, "Wrapped $text")
                    assertTrue(layout.getLineRight(0) - layout.getLineLeft(0) <= node.boundsInRoot.width + 1f, "Clipped $text")
                }
            } finally { scene.close() }
        }
    }

    private fun SemanticsNode.subtree(): List<SemanticsNode> = listOf(this) + children.flatMap { it.subtree() }
}
