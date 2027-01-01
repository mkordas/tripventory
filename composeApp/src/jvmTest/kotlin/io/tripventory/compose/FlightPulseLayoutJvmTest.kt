package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class FlightPulseLayoutJvmTest {
    @Test
    fun urgentGateAndDeadlineFieldsKeepFullTranslatedTextOnNarrowPhoneAndWideDesktop() {
        registerSkikoComposeImplementation()
        try {
            for ((width, fontScale) in listOf(360 to 2f, 1240 to 1f)) {
                val strings = UiStrings(UiLanguages.fromTag("de"))
                val density = Density(1f, fontScale)
                val scene = ImageComposeScene(width = width, height = 1800, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(LocalDensity provides density, LocalUiStrings provides strings) {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                PulseGateNotice("A08 → A24", strings.text(UiTextAviation.PULSE_AGE, 1), strings)
                                FlightDetailPanel {
                                    PulseDeadlineFields(DeadlineInput("2028-05-01", "23:00", "20", "35"),
                                        strings.text(UiTextAviation.PULSE_CAR), "Europe/Berlin", strings, onChange = {})
                                }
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
                    val notice = node("pulse-gate-notice").boundsInRoot
                    val gate = node("pulse-gate")
                    assertEquals(LiveRegionMode.Polite, gate.config.getOrNull(SemanticsProperties.LiveRegion))
                    assertTrue(gate.boundsInRoot.top >= notice.top && gate.boundsInRoot.bottom <= notice.bottom,
                        "The complete warning fits its notice")
                    val date = node("pulse-date").boundsInRoot
                    val time = node("pulse-time").boundsInRoot
                    val minimum = node("pulse-effort-true").boundsInRoot
                    val maximum = node("pulse-effort-false").boundsInRoot
                    if (fontScale == 2f) {
                        assertTrue(time.top >= date.bottom, "Date and time must stack on the large-text phone")
                        assertTrue(maximum.top >= minimum.bottom, "Effort inputs must stack on the large-text phone")
                    } else {
                        assertTrue(date.right < time.left && time.top < date.bottom, "Desktop date and time share one row")
                        assertTrue(minimum.right < maximum.left && minimum.top < maximum.bottom &&
                            maximum.top < minimum.bottom, "Desktop effort inputs share one row")
                    }
                    listOf(date, time, minimum, maximum).forEach {
                        assertTrue(it.left >= 0 && it.right <= width && it.width >= 44f && it.height >= 44f,
                            "Reachable, unclipped deadline control: $it at width $width")
                    }
                    val layouts = mutableListOf<TextLayoutResult>()
                    fun inspect(node: SemanticsNode) {
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        node.children.forEach(::inspect)
                    }
                    scene.semanticsOwners.forEach { inspect(it.unmergedRootSemanticsNode) }
                    listOf(strings.text(UiTextAviation.PULSE_GATE, "A08 → A24"),
                        strings.text(UiTextAviation.PULSE_MIN), strings.text(UiTextAviation.PULSE_MAX),
                        strings.text(UiTextAviation.PULSE_AGE, 1)).forEach { expected ->
                        assertTrue(layouts.any { expected == it.layoutInput.text.text }, expected)
                    }
                    val clipped = layouts.filter { it.hasVisualOverflow }
                    assertTrue(clipped.isEmpty(), clipped.joinToString { "${it.layoutInput.text} ${it.size}" })
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}
