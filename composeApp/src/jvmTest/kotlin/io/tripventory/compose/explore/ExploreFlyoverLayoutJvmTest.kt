package io.tripventory.compose.explore

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.shared.explore.FlyoverEstimate
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class ExploreFlyoverLayoutJvmTest {
    @Test
    fun fullEstimateAndBothCaveatsWrapAtDoubleTextSize() {
        val density = Density(1f, 2f)
        registerSkikoComposeImplementation()
        try {
            for (locale in listOf("en", "pl", "de", "es", "fr", "it", "pt")) {
                val strings = UiStrings(UiLanguages.fromTag(locale))
                val scene = ImageComposeScene(width = 288, height = 1400, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                            FlyoverCard(FlyoverEstimate(1_234, true), cached = true)
                        }
                    }
                }
                try {
                    scene.render(0L).close()
                    scene.render(32_000_000L).close()
                    val layouts = mutableListOf<TextLayoutResult>()
                    fun inspect(node: SemanticsNode) {
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        node.children.forEach(::inspect)
                    }
                    scene.semanticsOwners.forEach { inspect(it.unmergedRootSemanticsNode) }
                    assertTrue(layouts.size >= 5 && layouts.any { "25" in it.layoutInput.text.text }, locale)
                    layouts.forEach { assertTrue(!it.hasVisualOverflow, "$locale clipped: ${it.layoutInput.text}; widthOverflow=${it.didOverflowWidth}, heightOverflow=${it.didOverflowHeight}, size=${it.size}, constraints=${it.layoutInput.constraints}") }
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}
