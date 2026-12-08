package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.TravelSafety

/** The tier colour: calm teal for a safe haven, through amber and orange, to deep red for a no-go zone. */
internal fun TravelSafety.accent(): Color = when (this) {
    TravelSafety.SAFE_HAVEN -> Color(0xFF14A38B)
    TravelSafety.LOW_ALERT -> Color(0xFF43A047)
    TravelSafety.CAUTION -> Color(0xFFD9A400)
    TravelSafety.HIGH_ALERT -> Color(0xFFF2800A)
    TravelSafety.DANGER_ZONE -> Color(0xFFE5532D)
    TravelSafety.RED_ZONE -> Color(0xFFD32F2F)
    TravelSafety.NO_GO_ZONE -> Color(0xFF8E1B2D)
}

internal fun TravelSafety.labelKey(): String = when (this) {
    TravelSafety.SAFE_HAVEN -> UiText.OVERVIEW_SAFETY_1
    TravelSafety.LOW_ALERT -> UiText.OVERVIEW_SAFETY_2
    TravelSafety.CAUTION -> UiText.OVERVIEW_SAFETY_3
    TravelSafety.HIGH_ALERT -> UiText.OVERVIEW_SAFETY_4
    TravelSafety.DANGER_ZONE -> UiText.OVERVIEW_SAFETY_5
    TravelSafety.RED_ZONE -> UiText.OVERVIEW_SAFETY_6
    TravelSafety.NO_GO_ZONE -> UiText.OVERVIEW_SAFETY_7
}

/** A quiet one-line safety tier: a small shield, the tier name and seven dots of which the first [TravelSafety.level] are lit. */
@Composable
internal fun TravelSafetyBadge(safety: TravelSafety, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val accent = safety.accent()
    Row(modifier.testTag("travel-safety-${safety.name.lowercase()}"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(StatIcons.Shield, contentDescription = strings.text(UiText.OVERVIEW_SAFETY_TITLE), tint = accent, modifier = Modifier.size(14.dp))
        Text(
            strings.text(safety.labelKey()), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
            color = lerp(accent, MaterialTheme.colorScheme.onSurface, 0.3f)
        )
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            TravelSafety.entries.forEach { tier ->
                Box(Modifier.width(7.dp).height(3.dp).clip(RoundedCornerShape(50)).background(if (tier.level <= safety.level) accent else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)))
            }
        }
    }
}
