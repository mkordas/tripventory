package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith

@ExtendWith(ComposeSceneOnEdt::class)
@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightCsvExportLayoutJvmTest {
    @BeforeTest
    fun initSkiko() { registerSkikoComposeImplementation() }

    @AfterTest
    fun cleanupSkiko() { clearSkikoComposeImplementation() }

    @Test
    fun `export disclosure keeps its accessible name and fits at double text scale`() {
        val flights = listOf(SavedFlightOption(
            id = "layout-test", flightNumber = "LO123", routeLabel = "", status = "COMPLETED",
            departureZone = "Europe/Warsaw", arrivalZone = "Europe/London",
            originIata = "WAW", destinationIata = "LHR", carrierCode = "LO",
            dateOnly = true, timePrecision = "DATE_ONLY", scheduledDepartureLocal = "2024-01-03",
        ))
        for ((language, width) in listOf("de" to 320, "pl" to 360, "en" to 1280)) {
            val strings = UiStrings(UiLanguages.fromTag(language))
            val density = Density(1f, 2f)
            val storage = object : OfflineCacheStorage {
                private val values = mutableMapOf<String, String>()
                override fun getStringOrNull(key: String) = values[key]
                override fun putString(key: String, value: String) { values[key] = value }
                override fun remove(key: String) { values.remove(key) }
            }
            val cache = OfflineReadCache(storage, "export-layout")
            val dispatcher = StandardTestDispatcher()
            val scene = ImageComposeScene(width = width, height = 1200, density = density, coroutineContext = dispatcher) {
                TripventoryTheme {
                    CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                        Column(Modifier.fillMaxWidth().padding(16.dp).verticalScroll(rememberScrollState())) {
                            FlightCsvExportAction(flights, FlightHistoryAvailability.READY, strings, cache, canExport = { true })
                        }
                    }
                }
            }
            try {
                var frame = 0L
                fun settle() {
                    repeat(120) {
                        dispatcher.scheduler.runCurrent()
                        scene.render(frame).close()
                        frame += 32_000_000L
                        dispatcher.scheduler.runCurrent()
                        if (!scene.hasInvalidations()) return
                    }
                    error("Export layout never settled at width $width")
                }
                fun nodes() = scene.semanticsOwners.flatMap { it.unmergedRootSemanticsNode.subtree().toList() }
                fun node(tag: String) = nodes().single { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                fun checkControl(tag: String) {
                    val bounds = node(tag).touchBoundsInRoot
                    assertTrue(bounds.width >= 48f && bounds.height >= 48f && bounds.left >= 0f &&
                        bounds.right <= width.toFloat() && bounds.top >= 0f && bounds.bottom <= 1200f,
                        "$tag clipped or undersized ($language/$width): $bounds")
                }
                fun checkText(key: String, value: String = strings.text(key)): SemanticsNode {
                    val text = nodes().single { it.config.getOrNull(SemanticsProperties.Text)?.any { item -> item.text == value } == true }
                    val layouts = mutableListOf<TextLayoutResult>()
                    assertTrue(text.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts) == true)
                    val layout = layouts.single()
                    assertTrue(!layout.hasVisualOverflow, "$key overflows ($language/$width): " +
                        "width=${layout.didOverflowWidth}, height=${layout.didOverflowHeight}, " +
                        "size=${layout.size}, constraints=${layout.layoutInput.constraints}, lines=${layout.lineCount}")
                    val bounds = text.boundsInRoot
                    assertTrue(bounds.left >= 0f && bounds.right <= width.toFloat() && bounds.top >= 0f && bounds.bottom <= 1200f,
                        "$key is clipped ($language/$width): $bounds")
                    return text
                }
                fun checkDisclosure(expanded: Boolean) {
                    checkControl("open-flight-export")
                    checkText("flight.export.action")
                    assertEquals(strings.text(if (expanded) "experience.expanded" else "experience.collapsed"),
                        node("open-flight-export").config.getOrNull(SemanticsProperties.StateDescription))
                    assertEquals(expanded, nodes().any { it.config.getOrNull(SemanticsProperties.TestTag) == "flight-export-panel" })
                }
                fun toggle() {
                    assertTrue(node("open-flight-export").config.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true)
                    settle()
                }
                settle()
                checkDisclosure(false)
                toggle()
                checkDisclosure(true)
                checkControl("flight-export-openflights")
                checkControl("flight-export-myfr24")
                val title = checkText("flight.export.title")
                assertEquals(node("flight-export-panel").boundsInRoot.width, title.boundsInRoot.width,
                    "The heading must use the full available line width at large text scale")
                for (format in FlightCsvFormat.entries) {
                    checkText(format.slug, "${format.label} · ${flightHistoryCountText(strings, 1)}")
                }
                checkText("flight.export.openflights")
                checkText("flight.export.myfr24")
                toggle()
                checkDisclosure(false)
            } finally {
                scene.close()
            }
        }
    }

    private fun SemanticsNode.subtree(): Sequence<SemanticsNode> = sequence {
        yield(this@subtree)
        for (child in children) yieldAll(child.subtree())
    }
}
