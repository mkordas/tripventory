package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import io.tripventory.shared.domain.SavedFlightOption
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightOverviewCopyLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `flight count and settled airport copy are readable at 200 percent on a narrow phone`() {
        val width = 320
        val height = 640
        val density = Density(1f, 2f)
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        val flights = List(3) { index ->
            SavedFlightOption(id = "flight-$index", flightNumber = "LO381", routeLabel = "WAW → LHR",
                status = "COMPLETED", departureZone = "Europe/Warsaw", arrivalZone = "Europe/London")
        }
        var addActions = 0
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        FlightHistoryHeader(
                            flights, FlightHistoryAvailability.READY, editing = false, toolsOpen = false,
                            strings = strings, onRetry = {}, onAddOrClose = { addActions += 1 },
                            onImport = {}, onTools = {},
                        )
                        OverviewActiveWorldSetsBand(emptyList(), UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
                    }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
            val total = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "flight-history-total" }
            val add = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "open-flight-editor" }
            val emptyText = strings.text(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
            val empty = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == emptyText } == true }

            assertEquals("3 loty", total.config.getOrNull(SemanticsProperties.Text)?.single()?.text)
            for (target in listOf(total, empty)) {
                val box = target.boundsInRoot
                assertTrue(box.width > 0f && box.height > 0f && box.left >= 0f && box.top >= 0f &&
                    box.right <= width.toFloat() && box.bottom <= height.toFloat(), "Text clipped: $box")
                val layouts = mutableListOf<TextLayoutResult>()
                assertTrue(target.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                assertTrue(!layouts.single().hasVisualOverflow, "The complete localized text must remain readable")
            }

            val touch = add.touchBoundsInRoot
            assertTrue(touch.width >= 44f && touch.height >= 44f && touch.left >= 0f && touch.top >= 0f &&
                touch.right <= width.toFloat() && touch.bottom <= height.toFloat(), "Add control clipped or undersized: $touch")
            assertTrue(total.boundsInRoot.bottom <= add.boundsInRoot.top, "Large flight count must not collide with Add")
            scene.sendPointerEvent(PointerEventType.Press, add.boundsInRoot.center, type = PointerType.Touch)
            scene.sendPointerEvent(PointerEventType.Release, add.boundsInRoot.center, type = PointerType.Touch)
            scene.render(64_000_000L).close()
            assertEquals(1, addActions)
        } finally {
            scene.close()
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
