package io.tripventory.compose.wrapped

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.clearSkikoComposeImplementation
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.motion.LocalMotionAppInForeground
import io.tripventory.shared.domain.wrapped.AtlasRing
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalComposeUiApi::class, InternalComposeUiApi::class)
class WorldmarkAccessibilityTest {
    @Test
    fun largeTotalsWrapAndReducedMotionStartsPaused() {
        val density = Density(1f, 2f)
        val ring = AtlasRing(AtlasRingDomain.AIRPORTS, 12345, 23456, null)
        registerSkikoComposeImplementation()
        try {
            for (code in listOf("en", "pl", "de")) {
                val strings = UiStrings(UiLanguages.fromTag(code))
                val motion = WorldmarkMotion()
                // Narrow phone after card padding, row padding, icons and spacing.
                val scene = ImageComposeScene(width = 137, height = 480, density = density) {
                    TripventoryTheme {
                        CompositionLocalProvider(
                            LocalDensity provides density, LocalUiStrings provides strings,
                            LocalMotionAppInForeground provides true,
                        ) {
                            RunWorldmarkMotion(motion, reduced = true, visible = true)
                            LargeWorldmarkValue(ring, active = true, accent = Color.White)
                        }
                    }
                }
                try {
                    for (frame in 0L..4L) scene.render(frame * 16_000_000L).close()
                    assertFalse(motion.playing)
                    assertEquals(0f, motion.phase)
                    val layouts = mutableListOf<TextLayoutResult>()
                    fun inspect(node: SemanticsNode) {
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        node.children.forEach(::inspect)
                    }
                    scene.semanticsOwners.forEach { inspect(it.unmergedRootSemanticsNode) }
                    val layout = layouts.single()
                    assertTrue(layout.layoutInput.text.text.contains(strings.integer(12345)))
                    assertTrue(layout.layoutInput.text.text.contains(strings.integer(23456)))
                    assertTrue(layout.lineCount >= 2)
                    assertFalse(layout.hasVisualOverflow, "Clipped total in $code")
                } finally {
                    scene.close()
                }
            }
        } finally {
            clearSkikoComposeImplementation()
        }
    }
}
