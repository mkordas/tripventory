package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import io.tripventory.shared.domain.SavedFlightFilter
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

    private val width = 320
    private val height = 640
    private val density = Density(1f, 2f)
    private val strings = UiStrings(UiLanguages.fromTag("pl"))

    @Test
    fun `flight count and add action fit at 200 percent on a narrow phone`() {
        val flights = List(3) { index ->
            SavedFlightOption(id = "flight-$index", flightNumber = "LO381", routeLabel = "WAW → LHR",
                status = "COMPLETED", departureZone = "Europe/Warsaw", arrivalZone = "Europe/London")
        }
        var addActions = 0
        withPhoneScene(content = {
            FlightHistoryHeader(
                flights, FlightHistoryAvailability.READY, editing = false, toolsOpen = false,
                strings = strings, onRetry = {}, onAddOrClose = { addActions += 1 },
                onImport = {}, onTools = {},
            )
        }) { nodes ->
            val total = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "flight-history-total" }
            val add = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "open-flight-editor" }
            assertEquals("3 loty", total.config.getOrNull(SemanticsProperties.Text)?.single()?.text)
            assertFullyReadable(total, "Flights count")
            val touch = add.touchBoundsInRoot
            assertTrue(touch.width >= 44f && touch.height >= 44f && touch.left >= 0f && touch.top >= 0f &&
                touch.right <= width.toFloat() && touch.bottom <= height.toFloat(), "Add control clipped or undersized: $touch")
            assertTrue(total.boundsInRoot.bottom <= add.boundsInRoot.top, "Large flight count must not collide with Add")
            sendPointerEvent(PointerEventType.Press, add.boundsInRoot.center, type = PointerType.Touch)
            sendPointerEvent(PointerEventType.Release, add.boundsInRoot.center, type = PointerType.Touch)
            render(64_000_000L).close()
            assertEquals(1, addActions)
        }
    }

    @Test
    fun `scrolled Overview settled airport copy fits at 200 percent on a narrow phone`() {
        withPhoneScene(content = {
            OverviewActiveWorldSetsBand(emptyList(), UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
        }) { nodes ->
            val emptyText = strings.text(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
            val empty = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == emptyText } == true }
            assertFullyReadable(empty, "Overview settled airport copy")
        }
    }

    @Test
    fun `flight search and filters align and stack at double text size`() {
        for ((size, scale) in listOf(390 to 1f, 960 to 1f, 320 to 2f)) {
            withPhoneScene(width = size, density = Density(1f, scale), content = {
                FlightListFilterBar(emptyList(), SavedFlightFilter(), emptyMap(), strings) {}
            }) { nodes ->
                fun bounds(tag: String) = nodes.single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                }.boundsInRoot
                val search = bounds("flight-filter-search")
                val toggle = bounds("flight-filter-toggle")
                assertTrue(search.height >= 56f && toggle.height >= 56f)
                if (scale == 1f) {
                    assertEquals(search.top, toggle.top)
                    assertEquals(search.bottom, toggle.bottom)
                    assertTrue(search.right < toggle.left)
                } else {
                    assertTrue(search.bottom < toggle.top)
                    assertEquals(search.width, toggle.width)
                }
            }
        }
    }

    @Test
    fun `records fill the same Overview row as the standard tiles and open their source`() {
        val id = "00000000-0000-4000-8000-000000000123"
        for (size in listOf(390, 1010)) {
            var opened: String? = null
            withPhoneScene(width = size, density = Density(1f), content = {
                val summary = StatTileSpec(TripventoryIcons.Flight, "Flights", "7", null, "overview-stats-flights",
                    androidx.compose.material3.MaterialTheme.colorScheme.primary)
                OverviewStatTiles(
                    listOf(summary),
                    listOf(RecordTileData("airport-north", "Northernmost", "WAW", sourceId = id)),
                    null, onOpenEntity = { opened = it.entityId },
                )
            }) { nodes ->
                fun bounds(tag: String) = nodes.single {
                    it.config.getOrNull(SemanticsProperties.TestTag) == tag
                }.boundsInRoot
                val count = bounds("overview-stats-flights")
                val record = bounds("record-airport-north")
                assertEquals(count.top, record.top)
                assertEquals(count.bottom, record.bottom)
                assertTrue(count.right < record.left)
                sendPointerEvent(PointerEventType.Press, record.center, type = PointerType.Touch)
                sendPointerEvent(PointerEventType.Release, record.center, type = PointerType.Touch)
                render(64_000_000L).close()
                assertEquals(id, opened)
            }
        }
    }

    private fun withPhoneScene(
        width: Int = this.width,
        density: Density = this.density,
        content: @Composable () -> Unit,
        test: ImageComposeScene.(List<SemanticsNode>) -> Unit,
    ) {
        val scene = ImageComposeScene(width = width, height = height, density = density) {
            TripventoryTheme {
                CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) { content() }
                }
            }
        }
        try {
            scene.render(0L).close()
            scene.render(32_000_000L).close()
            scene.test(scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() })
        } finally {
            scene.close()
        }
    }

    private fun assertFullyReadable(target: SemanticsNode, surface: String) {
        val box = target.boundsInRoot
        assertTrue(box.width > 0f && box.height > 0f && box.left >= 0f && box.top >= 0f &&
            box.right <= width.toFloat() && box.bottom <= height.toFloat(), "$surface is clipped: $box")
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(target.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true,
            "$surface has no rendered text layout")
        val layout = layouts.single()
        assertTrue(!layout.hasVisualOverflow, "$surface overflows: ${layout.size}, ${layout.lineCount} lines")
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
