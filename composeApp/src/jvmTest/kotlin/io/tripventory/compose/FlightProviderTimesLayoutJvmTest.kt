package io.tripventory.compose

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
import io.tripventory.shared.api.FlightDetailTimesDto
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightProviderTimesLayoutJvmTest {
    @Test
    fun providerTimesFitNarrowPhoneWithDoubleTextSize() {
        val strings = UiStrings(UiLanguages.fromTag("de"))
        val density = Density(1f, 2f)
        val times = FlightDetailTimesDto(
            scheduledDeparture = "2024-01-03T00:05", scheduledArrival = "2024-01-03T05:00",
            revisedDeparture = "2024-01-03T00:30", revisedArrival = "2024-01-03T05:15",
            runwayDeparture = "2024-01-03T00:42",
        )
        registerSkikoComposeImplementation()
        try {
            val scene = ImageComposeScene(width = 288, height = 1400, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        FlightProviderTimePanel(times, strings)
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
                assertTrue(layouts.any { it.layoutInput.text.text == "2024-01-03 00:42 → —" })
                layouts.forEach { assertTrue(!it.hasVisualOverflow, "Clipped provider text: ${it.layoutInput.text}") }
            } finally {
                scene.close()
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}
