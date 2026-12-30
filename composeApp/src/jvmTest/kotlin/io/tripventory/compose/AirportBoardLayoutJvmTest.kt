package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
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
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class AirportBoardLayoutJvmTest {
    @Test
    fun largePolishRadarKeepsTheRefreshOutsideScrollingContent() {
        registerSkikoComposeImplementation()
        try {
            val strings = UiStrings(UiLanguages.fromTag("pl"))
            var refreshes = 0
            var closes = 0
            val scene = ImageComposeScene(width = 390, height = 844, density = Density(1f, 2f)) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxSize().padding(12.dp)) {
                            BoardRadarFrame(
                                title = "LO9001", onClose = { closes++ }, showRefresh = true,
                                refreshEnabled = true, onRefresh = { refreshes++ },
                            ) {
                                // Deliberately exceed the available body height. The actual
                                // production footer and header must remain outside its clip.
                                repeat(30) { Text("Informacje o locie $it") }
                            }
                        }
                    }
                }
            }
            try {
                repeat(6) { scene.render(it * 32_000_000L).close() }
                fun SemanticsNode.descendants(): List<SemanticsNode> = listOf(this) + children.flatMap { it.descendants() }
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.descendants() }
                fun node(tag: String) = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                val body = node("airport-radar-content").boundsInRoot
                val close = node("airport-radar-close")
                val refresh = node("airport-radar-refresh")
                for (target in listOf(close, refresh)) {
                    val box = target.boundsInRoot
                    assertTrue(box.width >= 48f && box.height >= 48f && box.left >= 0f && box.top >= 0f &&
                        box.right <= 390f && box.bottom <= 844f, "$box")
                }
                assertTrue(body.height > 0f && close.boundsInRoot.bottom <= body.top &&
                    body.bottom <= refresh.boundsInRoot.top, "The scroll viewport must not cover the fixed actions")
                assertTrue(assertNotNull(refresh.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
                assertEquals(1, refreshes)
                assertEquals(0, closes)
                assertTrue(assertNotNull(close.config.getOrNull(SemanticsActions.OnClick)?.action).invoke())
                assertEquals(1, refreshes)
                assertEquals(1, closes)
            } finally { scene.close() }
        } finally { clearSkikoComposeImplementation() }
    }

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
