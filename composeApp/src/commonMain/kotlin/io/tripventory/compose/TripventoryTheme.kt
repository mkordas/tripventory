package io.tripventory.compose

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Tripventory's shared visual language.
 *
 * The palette is deliberately brand-led rather than platform-dynamic so the same
 * information hierarchy and visual identity survive Android, iOS and the browser.
 */
private val TripventoryLightColors = lightColorScheme(
    primary = Color(0xFF315CFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE2E9FF),
    onPrimaryContainer = Color(0xFF14265F),
    secondary = Color(0xFF008F7A),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD1F5EC),
    onSecondaryContainer = Color(0xFF003B32),
    tertiary = Color(0xFFB66A16),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFFFE8CC),
    onTertiaryContainer = Color(0xFF3B2000),
    error = Color(0xFFBA1A1A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = Color(0xFFF6F7FB),
    onBackground = Color(0xFF171B2A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF171B2A),
    surfaceVariant = Color(0xFFEDF0F7),
    onSurfaceVariant = Color(0xFF454B5B),
    outline = Color(0xFFD9DEEA),
    outlineVariant = Color(0xFFE8EBF2),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFFAFAFD),
    surfaceContainer = Color(0xFFF2F4F9),
    surfaceContainerHigh = Color(0xFFEBEEF5),
    surfaceContainerHighest = Color(0xFFE3E7F0)
)

private val TripventoryDarkColors = darkColorScheme(
    primary = Color(0xFF9AAEFF),
    onPrimary = Color(0xFF09246F),
    primaryContainer = Color(0xFF233F9B),
    onPrimaryContainer = Color(0xFFE0E6FF),
    secondary = Color(0xFF65DCC5),
    onSecondary = Color(0xFF00382F),
    secondaryContainer = Color(0xFF005145),
    onSecondaryContainer = Color(0xFFB9F2E6),
    tertiary = Color(0xFFFFB96D),
    onTertiary = Color(0xFF482900),
    tertiaryContainer = Color(0xFF663D00),
    onTertiaryContainer = Color(0xFFFFDDB8),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF0D1220),
    onBackground = Color(0xFFE8EBF5),
    surface = Color(0xFF141B2B),
    onSurface = Color(0xFFE8EBF5),
    surfaceVariant = Color(0xFF252D40),
    onSurfaceVariant = Color(0xFFC2C9DA),
    outline = Color(0xFF596277),
    outlineVariant = Color(0xFF343D52),
    surfaceContainerLowest = Color(0xFF090E19),
    surfaceContainerLow = Color(0xFF111827),
    surfaceContainer = Color(0xFF182133),
    surfaceContainerHigh = Color(0xFF202A3E),
    surfaceContainerHighest = Color(0xFF29344A)
)

private val TripventoryShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val TripventoryTypography = Typography().let { base ->
    base.copy(
        displayLarge = base.displayLarge.copy(
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-1.4).sp,
            fontFeatureSettings = "tnum"
        ),
        displayMedium = base.displayMedium.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.9).sp,
            fontFeatureSettings = "tnum"
        ),
        displaySmall = base.displaySmall.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.5).sp,
            fontFeatureSettings = "tnum"
        ),
        headlineLarge = base.headlineLarge.copy(
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.6).sp,
            fontFeatureSettings = "tnum"
        ),
        headlineMedium = base.headlineMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.3).sp,
            fontFeatureSettings = "tnum"
        ),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = base.labelLarge.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.2.sp)
    )
}

@Composable
fun TripventoryTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) TripventoryDarkColors else TripventoryLightColors,
        typography = TripventoryTypography,
        shapes = TripventoryShapes,
        content = content
    )
}
