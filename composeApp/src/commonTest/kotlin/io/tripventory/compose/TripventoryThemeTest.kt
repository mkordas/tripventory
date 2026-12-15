package io.tripventory.compose

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class TripventoryThemeTest {
    @Test
    fun approvedPaletteAndIndependentRoles() {
        val theme = TripventoryDarkColors
        val semantic = TripventorySemanticColors
        assertEquals(Color(0xFF101522), theme.background)
        assertEquals(Color(0xFF202A3C), theme.surface)
        assertEquals(Color(0xFF879CF3), theme.primary)
        assertEquals(Color(0xFF48B591), semantic.success)
        assertEquals(Color(0xFFDEB878), semantic.achievement)
        assertNotEquals(semantic.success, theme.secondary)
        assertNotEquals(semantic.warning, semantic.achievement)
    }

    @Test
    fun textAndStatusPairsMeetAaContrast() {
        val theme = TripventoryDarkColors
        val semantic = TripventorySemanticColors
        val pairs = listOf(
            theme.onBackground to theme.background,
            theme.onSurface to theme.surface,
            theme.onSurfaceVariant to theme.surfaceContainerHighest,
            theme.onPrimary to theme.primary,
            theme.onPrimaryContainer to theme.primaryContainer,
            theme.onSecondary to theme.secondary,
            theme.onSecondaryContainer to theme.secondaryContainer,
            theme.onTertiary to theme.tertiary,
            theme.onTertiaryContainer to theme.tertiaryContainer,
            theme.onError to theme.error,
            theme.onErrorContainer to theme.errorContainer,
            theme.primary to theme.surfaceContainerHighest,
            semantic.success to theme.surfaceContainerHighest,
            semantic.onSuccess to semantic.success,
            semantic.onSuccessContainer to semantic.successContainer,
            semantic.achievement to theme.surfaceContainerHighest,
            semantic.warning to theme.surfaceContainerHighest,
        )
        pairs.forEach { (foreground, background) ->
            val light = maxOf(foreground.luminance(), background.luminance())
            val dark = minOf(foreground.luminance(), background.luminance())
            assertTrue((light + 0.05f) / (dark + 0.05f) >= 4.5f, "$foreground on $background")
        }
    }
}
