package io.tripventory.compose

import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import io.tripventory.compose.explore.PlannedHandoff
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.flight.preview.*
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightModeHandoffJvmTest {
    @BeforeTest fun setup() = registerSkikoComposeImplementation()
    @AfterTest fun cleanup() = clearSkikoComposeImplementation()

    private val strings = UiStrings(UiLanguages.fromTag("en"))
    private val bounds = PreviewUtcBounds(Instant.parse("2032-12-21T20:00:00Z"), Instant.parse("2032-12-21T22:00:00Z"))

    private fun route(id: String, to: String) = HandoffRoute(
        PreviewInput(
            id, PreviewAirport("AAA", GeoPoint(0.0, 0.0)), PreviewAirport(to, GeoPoint(0.0, 10.0)),
            listOf(PreviewPathPart(listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 10.0)))), PreviewPathKind.GREAT_CIRCLE, bounds,
        ),
        listOf(
            PlannedSight("a", "Alpha", GeoPoint(0.3, 2.0), 222_000.0, Instant.parse("2032-12-21T20:30:00Z"), WindowAdviceSide.LEFT),
            PlannedSight("b", "Beta", GeoPoint(-0.3, 5.0), 556_000.0, Instant.parse("2032-12-21T21:00:00Z"), WindowAdviceSide.RIGHT),
        ),
    )

    @Test
    fun offerAsksWhichFlightThenListsPlannedSightsAndHidesOffRoute() {
        val routes = listOf(route("f1", "BBB"), route("f2", "CCC"))
        val chosen = mutableStateOf<HandoffRoute?>(null)
        val position = mutableStateOf<GeoPoint?>(null)
        var opened: String? = null
        val scene = ImageComposeScene(width = 360, height = 900, density = Density(1f)) {
            TripventoryTheme {
                PlannedHandoff(routes, chosen.value, { chosen.value = it }, position.value, null, strings) { opened = it }
            }
        }
        try {
            scene.render(0L).close()
            assertTrue("Which flight?" in text(scene))
            assertNull(find(scene, "flight-window-planned"))
            find(scene, "flight-window-planned-offer")!!.config[SemanticsActions.OnClick].action?.invoke()
            scene.render(32_000_000L).close()
            // No GPS: whole list, approximate times labelled.
            val planned = text(assertNotNull(find(scene, "flight-window-planned")))
            assertTrue("Along the planned route" in planned && "Coming up" !in planned && "Alpha" in planned && "Beta" in planned && "Approximate times" in planned, planned)
            assertTrue("around 20:30 UTC" in planned, planned)
            // On route, past Alpha by more than 20 km: Alpha disappears and the side is live.
            position.value = GeoPoint(0.0, 3.0)
            scene.render(64_000_000L).close()
            val onRoute = text(assertNotNull(find(scene, "flight-window-planned")))
            assertTrue("Coming up" in onRoute && "Along the planned route" !in onRoute, onRoute)
            assertTrue("Alpha" !in onRoute && "Beta" in onRoute && "Right" in onRoute && "Approximate" !in onRoute, onRoute)
            find(scene, "flight-window-planned-sight-b")!!.config[SemanticsActions.OnClick].action?.invoke()
            assertEquals("b", opened)
            // 60 km off the route.
            position.value = GeoPoint(0.54, 5.0)
            scene.render(96_000_000L).close()
            assertNotNull(find(scene, "flight-window-planned-off-route"))
            assertTrue("Along the planned route" in text(assertNotNull(find(scene, "flight-window-planned"))))
            assertNull(find(scene, "flight-window-planned-sight-a"))
            assertNull(find(scene, "flight-window-planned-sight-b"))
        } finally {
            scene.close()
        }
    }

    private fun text(scene: ImageComposeScene) = scene.semanticsOwners.joinToString(" ") { text(it.unmergedRootSemanticsNode) }
    private fun text(node: SemanticsNode): String =
        (node.config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text } +
            " " + node.children.joinToString(" ") { text(it) }).trim()

    private fun find(scene: ImageComposeScene, tag: String): SemanticsNode? =
        scene.semanticsOwners.firstNotNullOfOrNull { find(it.unmergedRootSemanticsNode, tag) }

    private fun find(node: SemanticsNode, tag: String): SemanticsNode? {
        if (node.config.getOrNull(SemanticsProperties.TestTag) == tag) return node
        return node.children.firstNotNullOfOrNull { find(it, tag) }
    }
}
