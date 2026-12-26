package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.datetime.todayIn
import kotlin.time.Clock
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
import io.tripventory.compose.timeline.LogbookRow
import io.tripventory.shared.api.LogbookEntryDto
import java.lang.reflect.Proxy
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class RoadTripGpxLayoutJvmTest {
    @BeforeTest
    fun initSkiko() {
        registerSkikoComposeImplementation()
    }

    @AfterTest
    fun cleanupSkiko() {
        clearSkikoComposeImplementation()
    }

    @Test
    fun `German GPX choice remains readable at 200 percent`() {
        for (width in listOf(320, 920)) {
            val height = 640
            val density = Density(1f, 2f)
            val strings = UiStrings(UiLanguages.fromTag("de"))
            val scene = ImageComposeScene(width = width, height = height, density = density) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            RoadTripGpxImportPanel(
                                api = noCalls<RoadTripApi>(),
                                travelDataApi = noCalls<TravelDataApi>(),
                                strings = strings,
                                onCreated = { error("Initial GPX card must not create a trip") },
                                onOpenLogbook = { error("Initial display must not navigate") },
                            )
                        }
                    }
                }
            }
            try {
                scene.render(0L).close()
                scene.render(32_000_000L).close()
                val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                val choose = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == "road-trip-gpx-pick-file" }
                val touch = choose.touchBoundsInRoot
                assertTrue(touch.width >= 44f && touch.height >= 44f && touch.left >= 0f && touch.top >= 0f &&
                    touch.right <= width.toFloat() && touch.bottom <= height.toFloat(), "GPX choice clipped or undersized: $touch")
                for ((key, short) in listOf(UiTextWorld.ROAD_GPX_IMPORT_TITLE to "GPX",
                        UiTextWorld.LOGBOOK_TITLE to strings.text(UiTextWorld.ROAD_LOG_SHORT))) {
                    val full = strings.text(key)
                    val text = if (width < 600) short else full
                    assertTrue(nodes.any { full in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() })
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == text } == true }
                    val bounds = node.boundsInRoot
                    assertTrue(bounds.width > 0f && bounds.height > 0f && bounds.left >= 0f && bounds.top >= 0f &&
                        bounds.right <= width.toFloat() && bounds.bottom <= height.toFloat(), "$key clipped: $bounds")
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    assertTrue(!layouts.single().hasVisualOverflow, "$key ($text) overflows at 200% (width $width): $bounds")
                }
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `date steps replace placeholders and keep a complete range on phone and desktop`() {
        val strings = UiStrings(UiLanguages.fromTag("pl"))
        val year = Clock.System.todayIn(kotlinx.datetime.TimeZone.currentSystemDefault()).year - 1
        for (width in listOf(320, 440)) {
            val from = androidx.compose.runtime.mutableStateOf("")
            val to = androidx.compose.runtime.mutableStateOf("")
            val dispatcher = StandardTestDispatcher()
            val scene = ImageComposeScene(width = width, height = 1000, density = Density(1f), coroutineContext = dispatcher) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalUiStrings provides strings) {
                        // Match the vertically scrolling Trips host. The grid must measure all
                        // rows even when the last week extends below the viewport.
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                            StepDateRangeField(from.value, to.value, { f, t -> from.value = f; to.value = t },
                                strings.text(UiTextWorld.ROAD_DATES_OPTIONAL), "dates")
                        }
                    }
                }
            }
            try {
                var frame = 0L
                // Each step replaces a grid of nodes. Finish layout and pending effects on the
                // same test thread before reading bounds or disposing the scene.
                fun settle() {
                    repeat(120) {
                        dispatcher.scheduler.runCurrent()
                        scene.render(frame).close()
                        frame += 32_000_000L
                        dispatcher.scheduler.runCurrent()
                        if (!scene.hasInvalidations()) return
                    }
                    error("Date picker never settled at width $width")
                }
                settle()
                for (tag in listOf("dates", "dates-year-$year", "dates-month-1", "dates-day-3", "dates-end-$year-01-05")) {
                    val nodes = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    assertTrue(nodes.none { it.config.getOrNull(SemanticsProperties.Text)?.any { t -> t.text == "–" } == true })
                    val node = nodes.single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                    assertTrue(node.boundsInRoot.width > 0 && node.boundsInRoot.right <= width, tag)
                    assertTrue(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true, tag)
                    settle()
                }
                assertTrue(from.value == "$year-01-03" && to.value == "$year-01-05")
            } finally {
                scene.close()
            }
        }
    }

    @Test
    fun `logbook exposes selection changes on the actionable row only`() {
        val selected = androidx.compose.runtime.mutableStateOf<Boolean?>(false)
        val scene = ImageComposeScene(width = 390, height = 300, density = Density(1f)) {
            TripventoryTheme {
                CompositionLocalProvider(LocalUiStrings provides UiStrings(UiLanguages.fromTag("pl"))) {
                    LogbookRow(LogbookEntryDto("id", "TRIP", "2025-03-08", title = "Route"),
                        onOpen = { selected.value = true }, selected = selected.value)
                }
            }
        }
        try {
            var frame = 0L
            fun row(): SemanticsNode {
                repeat(2) {
                    scene.render(frame).close()
                    frame += 32_000_000L
                }
                return scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                    .single { it.config.getOrNull(SemanticsActions.OnClick) != null }
            }
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == false)
            assertTrue(row().config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == true)
            selected.value = null
            assertTrue(row().config.getOrNull(SemanticsProperties.Selected) == null)
        } finally {
            scene.close()
        }
    }

    private inline fun <reified T : Any> noCalls(): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { proxy, method, args ->
            // Compose can compare remembered inputs, but rendering must not call API operations.
            when (method.name) {
                "equals" -> proxy === args?.singleOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "NoCalls(${T::class.java.simpleName})"
                else -> error("Unexpected API call: ${method.name}")
            }
        } as T

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
