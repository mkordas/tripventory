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
import androidx.compose.ui.semantics.SemanticsProperties
import io.tripventory.shared.api.FlightMedianDto
import io.tripventory.shared.api.FlightStationDto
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
        var loads = 0
        val times = FlightDetailTimesDto(
            departure = FlightStationDto("BCN", "1", "A2", checkIn = "11–14"),
            arrival = FlightStationDto("HEL", "2", belt = "7"),
            aircraftModel = "Example 200", registration = "SYNTH", modeS = "A12F00",
            filedRoute = "DCT EXAMP", delaysAvailable = true,
            scheduledDeparture = "2024-01-03T00:05", scheduledArrival = "2024-01-03T05:00",
            revisedDeparture = "2024-01-03T00:30", revisedArrival = "2024-01-03T05:15",
            runwayDeparture = "2024-01-03T00:42",
        )
        registerSkikoComposeImplementation()
        try {
            val scene = ImageComposeScene(width = 288, height = 4000, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        FlightProviderTimePanel(times, strings) {
                            loads++
                            listOf(FlightMedianDto("EFHK", false, -4, 27, "2024-01-01", "2024-02-01"))
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                fun node(tag: String): SemanticsNode {
                    fun find(node: SemanticsNode): SemanticsNode? {
                        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
                        return node.children.firstNotNullOfOrNull(::find)
                    }
                    return scene.semanticsOwners.firstNotNullOf { find(it.unmergedRootSemanticsNode) }
                }
                listOf("departure-iata", "arrival-iata", "registration", "mode-s").forEach { suffix ->
                    val code = node("flight-provider-copy-$suffix")
                    assertTrue(code.config.getOrNull(SemanticsActions.OnClick)?.action != null, suffix)
                    assertTrue(code.boundsInRoot.height >= 44f, suffix)
                }
                fun click(tag: String) {
                    assertTrue(node(tag).config[SemanticsActions.OnClick].action!!.invoke())
                }
                click("flight-filed-route")
                scene.render(64_000_000L).close()
                assertTrue(loads == 0)
                click("flight-delay-history")
                repeat(4) { scene.render(96_000_000L + it * 32_000_000L).close() }
                assertTrue(loads == 1)
                val layouts = mutableListOf<TextLayoutResult>()
                fun inspect(node: SemanticsNode) {
                    node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                    node.children.forEach(::inspect)
                }
                scene.semanticsOwners.forEach { inspect(it.unmergedRootSemanticsNode) }
                assertTrue(layouts.any { it.layoutInput.text.text == "2024-01-03 00:42 → —" })
                listOf("DCT EXAMP", "11–14", "A2", "7", "EFHK", "-4 min", "BCN", "HEL", "SYNTH", "A12F00").forEach { expected ->
                    assertTrue(layouts.any { expected in it.layoutInput.text.text }, expected)
                }
                val clipped = layouts.filter { it.hasVisualOverflow }
                assertTrue(clipped.isEmpty(), clipped.joinToString { "${it.layoutInput.text} ${it.size} ${it.multiParagraph.width} ${it.multiParagraph.height}" })
            } finally {
                scene.close()
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}
