package io.tripventory.compose.autopilot

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAutopilot
import io.tripventory.shared.autopilot.TravelFingerprintDelta

/**
 * Discovery celebration banner (AP09): "You visited · [place] · 9.8/10".
 * Uses Champagne Gold highlight for 9.5+ places and honors reduced motion.
 */
@Composable
fun DiscoveryMomentOverlay(
    visible: Boolean,
    strings: UiStrings,
    placeName: String,
    score: Double?,
    reducedMotion: Boolean,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val isGold = (score ?: 0.0) >= 9.5
    val scoreText = score?.toString() ?: "—"
    val copy = strings.text(UiTextAutopilot.DISCOVERY_MOMENT)
        .replace("{place}", placeName)
        .replace("{score}", scoreText)

    val content: @Composable () -> Unit = {
        Surface(
            shape = RoundedCornerShape(18.dp),
            color = if (isGold) TripventorySemanticColors.achievementContainer else TripventorySemanticColors.successContainer,
            border = BorderStroke(
                width = 1.5.dp,
                color = if (isGold) TripventorySemanticColors.achievement else TripventorySemanticColors.hub
            ),
            modifier = modifier.fillMaxWidth().testTag("autopilot-discovery-moment")
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = copy,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = if (isGold) TripventorySemanticColors.onAchievementContainer else TripventorySemanticColors.onSuccessContainer,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = onUndo) { Text(strings.text(UiTextAutopilot.DISCOVERY_UNDO)) }
                TextButton(onClick = onDismiss) { Text("OK") }
            }
        }
    }

    if (reducedMotion) {
        if (visible) content()
    } else {
        AnimatedVisibility(visible = visible, enter = fadeIn(), exit = fadeOut()) { content() }
    }
}

/**
 * First-visit Country #N welcome overlay with Champagne Gold Travel Fingerprint contour (AP12).
 */
@Composable
fun CountryWelcomeOverlay(
    strings: UiStrings,
    delta: TravelFingerprintDelta,
    countryName: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val label = strings.text(UiTextAutopilot.COUNTRY_WELCOME)
        .replace("{number}", delta.ordinalNumber.toString())
        .replace("{country}", countryName)
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = Color(0xF0101522),
        border = BorderStroke(1.5.dp, TripventorySemanticColors.achievement),
        modifier = modifier.fillMaxWidth().testTag("autopilot-country-welcome")
    ) {
        Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Canvas(modifier = Modifier.fillMaxWidth().height(54.dp)) {
                val cx = size.width / 2f
                val cy = size.height / 2f
                drawCircle(TripventorySemanticColors.achievement.copy(alpha = 0.25f), radius = 26f, center = Offset(cx, cy))
                drawCircle(TripventorySemanticColors.achievement, radius = 22f, center = Offset(cx, cy), style = Stroke(width = 3f))
                drawCircle(TripventorySemanticColors.hub, radius = 10f, center = Offset(cx, cy), style = Stroke(width = 2f))
            }
            Text(
                text = label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = TripventorySemanticColors.onAchievementContainer
            )
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text("OK") }
        }
    }
}
