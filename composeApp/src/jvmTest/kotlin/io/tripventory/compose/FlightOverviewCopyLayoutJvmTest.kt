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
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.airports.AirportSetProgress
import io.tripventory.shared.offline.airports.AirportWorldSet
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
    fun `planned flight choice wraps its date and route at 200 percent`() {
        val plan = SavedFlightOption("one", "LH1363", "KRK → FRA", "PLANNED",
            departureZone = "Europe/Warsaw", arrivalZone = "Europe/Berlin", scheduledDepartureLocal = "2030-01-02T08:00")
        withPhoneScene(content = {
            PlanChoice(plan, strings, checked = true, enabled = true, wide = false) {}
        }) { nodes ->
            val labels = nodes.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
            assertTrue(labels.size >= 2)
            labels.forEach { assertFullyReadable(it, "Flight selection") }
        }
    }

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

    @Test
    fun `unknown airport history never claims a settled empty result at 200 percent`() {
        withPhoneScene(content = {
            OverviewActiveWorldSetsBand(emptyList(), UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED,
                historyIncomplete = true)
        }) { nodes ->
            val incompleteText = strings.text(UiTextWorld.OVERVIEW_AIRPORT_HISTORY_INCOMPLETE)
            val incomplete = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == incompleteText } == true }
            assertFullyReadable(incomplete, "Overview incomplete airport history")
            val settled = strings.text(UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
            assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == settled } == true })
        }
    }

    @Test
    fun `one polar visit stands alone without a target at 200 percent`() {
        val visited = AirportSnapshotEntryDto("polar-a", "AAA", name = "Test A", lifecycleStatus = "ACTIVE")
        val other = visited.copy(geoEntityId = "polar-b", iataCode = "BBB", name = "Test B")
        val polar = AirportSetProgress(AirportWorldSet.POLAR_RUNWAYS, listOf(visited, other), listOf(visited))
        withPhoneScene(content = {
            OverviewActiveWorldSetsBand(listOf(polar), UiTextWorld.OVERVIEW_WORLD_SETS_EMPTY_SETTLED)
        }) { nodes ->
            val labels = nodes.mapNotNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text?.let { label ->
                    assertFullyReadable(node, label)
                    label
                }
            }
            assertEquals(
                setOf(strings.text(UiTextWorld.OVERVIEW_SECTION_WORLD_SETS), "1",
                    strings.text(UiTextWorld.OVERVIEW_AIRPORT_POLAR), "AAA"),
                labels.toSet()
            )
            assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null })
        }
    }

    @Test
    fun `airport score absence stays distinct at 200 percent`() {
        val entry = AirportSnapshotEntryDto("airport", "KRK", name = "Test Airport", lifecycleStatus = "ACTIVE")
        for (known in listOf(false, true)) {
            withPhoneScene(content = {
                AirportPassportScore(AirportPassportData(entry, AirportPassportFacts(), publishedScoresAvailable = known))
            }) { nodes ->
                val expected = if (known) "airport-passport-unrated" else "airport-passport-score-unknown"
                val unexpected = if (known) "airport-passport-score-unknown" else "airport-passport-unrated"
                val status = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == expected }
                assertFullyReadable(status, "Airport rating status")
                val label = strings.text(if (known) UiTextAviation.AIRPORT_SCORE_UNRATED else UiTextAviation.AIRPORT_SCORE_UNKNOWN)
                assertTrue(status.config.getOrNull(SemanticsProperties.Text)?.single()?.text?.contains(label) == true)
                assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.TestTag) == unexpected })
            }
        }
    }

    @Test
    fun `rated airport profile wraps its rank and all five criteria at 200 percent`() {
        val score = PublishedSightScore(
            SightScore(900, 800, 700, 600, 500, rationale = "Synthetic", source = "TEST", status = SightScoreStatus.REVIEWED),
            rank = 168, ordinal = 168, rankedCount = 168, reviewedOn = "2026-12-01"
        )
        val entry = AirportSnapshotEntryDto("airport", "KRK", name = "Test Airport", lifecycleStatus = "ACTIVE", score = score)
        withPhoneScene(sceneHeight = 1600, content = {
            AirportPassportScore(AirportPassportData(entry, AirportPassportFacts(), publishedScoresAvailable = true))
        }) { nodes ->
            val labels = listOf(
                UiTextAviation.AIRPORT_SCORE_TITLE, UiTextWorld.SIGHT_SCORE_WOW, UiTextWorld.SIGHT_SCORE_UNIQUE,
                UiTextAviation.AIRPORT_SCORE_DISCOVER, UiTextWorld.SIGHT_SCORE_ATMOSPHERE, UiTextAviation.AIRPORT_SCORE_COMFORT
            ).map { strings.text(it) } + strings.text(UiTextAviation.AIRPORT_SCORE_RANK, "168", "168")
            labels.forEach { label ->
                val node = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true }
                assertFullyReadable(node, label, sceneHeight = 1600)
            }
            val total = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "7,50" } == true }
            assertFullyReadable(total, "Airport score total", sceneHeight = 1600)
        }
    }

    @Test
    fun `maximum airport score is fully readable at 200 percent`() {
        val score = PublishedSightScore(
            SightScore(1000, 1000, 1000, 1000, 1000, rationale = "Synthetic", source = "TEST", status = SightScoreStatus.REVIEWED),
            rank = 1, ordinal = 1, rankedCount = 168, reviewedOn = "2026-12-01"
        )
        val entry = AirportSnapshotEntryDto("airport", "KRK", name = "Test Airport", lifecycleStatus = "ACTIVE", score = score)
        withPhoneScene(sceneHeight = 1600, content = {
            AirportPassportScore(AirportPassportData(entry, AirportPassportFacts(), publishedScoresAvailable = true))
        }) { nodes ->
            val total = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == "10,00" } == true }
            assertFullyReadable(total, "Maximum airport score total", sceneHeight = 1600)
        }
    }

    private fun withPhoneScene(
        sceneHeight: Int = height,
        width: Int = this.width,
        density: Density = this.density,
        content: @Composable () -> Unit,
        test: ImageComposeScene.(List<SemanticsNode>) -> Unit,
    ) {
        val scene = ImageComposeScene(width = width, height = sceneHeight, density = density) {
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

    private fun assertFullyReadable(target: SemanticsNode, surface: String, sceneHeight: Int = height) {
        val box = target.boundsInRoot
        assertTrue(box.width > 0f && box.height > 0f && box.left >= 0f && box.top >= 0f &&
            box.right <= width.toFloat() && box.bottom <= sceneHeight.toFloat(), "$surface is clipped: $box")
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(target.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true,
            "$surface has no rendered text layout")
        val layout = layouts.single()
        assertTrue(!layout.hasVisualOverflow, "$surface overflows: ${layout.size}, ${layout.lineCount} lines, " +
            "width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}, " +
            "paragraph=${layout.multiParagraph.width} x ${layout.multiParagraph.height}")
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
