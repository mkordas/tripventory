package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDelayIndexDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AirportBoardLayoutJvmTest {
    @Test
    fun largePolishBoardKeepsTheInformationAndFlightActionsUsable() {
        registerSkikoComposeImplementation()
        try {
            val strings = UiStrings(UiLanguages.fromTag("pl"))
            val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f, 2f)) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxSize().padding(12.dp)) {
                            DisruptionGauge(AirportDelayIndexDto("HIGH", 50, 1, 2, 25, "Fixture"))
                            AirportBoardRows(
                                listOf(AirportBoardFlightDto("LO9001", "LOT", "DEPARTURE", "FRA", "Frankfurt Airport",
                                    "2026-12-05T09:00", "2026-12-05T09:25", status = "Delayed", delayMinutes = 25)),
                                AirportDirectoryItemDto("sample-krk", iataCode = "KRK", name = "Krakow Airport", lifecycleStatus = "ACTIVE"),
                                api = null, departures = true,
                            )
                        }
                    }
                }
            }
            try {
                repeat(6) { scene.render(it * 32_000_000L).close() }
                fun SemanticsNode.descendants(): List<SemanticsNode> = listOf(this) + children.flatMap { it.descendants() }
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.descendants() }
                for (tag in listOf("airport-board-info", "airport-board-flight-0")) {
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    assertNotNull(node.config.getOrNull(SemanticsActions.OnClick))
                    val box = node.boundsInRoot
                    assertTrue(box.width >= 48f && box.height >= 48f && box.left >= 0f && box.top >= 0f &&
                        box.right <= 390f && box.bottom <= 844f, "$tag: $box")
                }
                val row = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "airport-board-flight-0" }
                val text = row.descendants().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.joinToString(" ") { it.text }
                assertTrue("LO9001" in text && "FRA" in text && "+25 min" in text)
            } finally { scene.close() }
        } finally { clearSkikoComposeImplementation() }
    }
}
