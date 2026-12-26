package io.tripventory.compose

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Confirmed outcomes and exceptional achievements, independent of interaction and rarity colors. */
internal object TripventorySemanticColors {
    // Travel highlights describe the experience independently of rarity or safety ratings.
    val hub = Color(0xFF5EEAD4)
    val challengingApproach = Color(0xFFFB923C)
    val polar = Color(0xFF7CC0FF)
    val success = Color(0xFF48B591)
    val onSuccess = Color(0xFF101522)
    val successContainer = Color(0xFF19382F)
    val onSuccessContainer = Color(0xFFA9E9D1)
    val achievement = Color(0xFFDEB878)
    val onAchievement = Color(0xFF302415)
    val achievementContainer = Color(0xFF443521)
    val onAchievementContainer = Color(0xFFF9E1B9)
    val warning = Color(0xFFFFB96D)
    val warningContainer = Color(0xFF3A2E20)
    val onWarningContainer = Color(0xFFFFD9AD)
}

/**
 * Tripventory's shared visual language.
 *
 * The palette is deliberately brand-led rather than platform-dynamic so the same
 * information hierarchy and visual identity survive Android, iOS and the browser.
 * Dark is the sole application appearance, independent of system preference.
 */
internal val TripventoryDarkColors = darkColorScheme(
    primary = Color(0xFF879CF3),
    onPrimary = Color(0xFF101522),
    primaryContainer = Color(0xFF293553),
    onPrimaryContainer = Color(0xFFE0E6FF),
    secondary = Color(0xFFBAC6E5),
    onSecondary = Color(0xFF172139),
    secondaryContainer = Color(0xFF293553),
    onSecondaryContainer = Color(0xFFDCE4FC),
    tertiary = TripventorySemanticColors.achievement,
    onTertiary = TripventorySemanticColors.onAchievement,
    tertiaryContainer = TripventorySemanticColors.achievementContainer,
    onTertiaryContainer = TripventorySemanticColors.onAchievementContainer,
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
    background = Color(0xFF101522),
    onBackground = Color(0xFFE8EBF5),
    surface = Color(0xFF202A3C),
    onSurface = Color(0xFFE8EBF5),
    surfaceVariant = Color(0xFF252D40),
    onSurfaceVariant = Color(0xFFC2C9DA),
    outline = Color(0xFF77839A),
    outlineVariant = Color(0xFF343D52),
    surfaceContainerLowest = Color(0xFF0C111C),
    surfaceContainerLow = Color(0xFF171E2D),
    surfaceContainer = Color(0xFF1C2535),
    surfaceContainerHigh = Color(0xFF202A3C),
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
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = TripventoryDarkColors,
        typography = TripventoryTypography,
        shapes = TripventoryShapes,
        content = content
    )
}
