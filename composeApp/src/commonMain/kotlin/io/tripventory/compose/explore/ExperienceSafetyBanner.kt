package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.TravelAdvisoryDto
import io.tripventory.shared.api.TravelAdvisoryLevel

private fun TravelAdvisoryLevel.accent(): Color = when (this) {
    TravelAdvisoryLevel.NO_WARNING -> Color(0xFF64748B)
    TravelAdvisoryLevel.PARTS_OF_COUNTRY -> Color(0xFFD9A400)
    TravelAdvisoryLevel.ESSENTIAL_ONLY -> Color(0xFFF2800A)
    TravelAdvisoryLevel.DO_NOT_TRAVEL -> Color(0xFFE53935)
}

/** Dated official-advice evidence, never a current safety guarantee. */
@Composable
internal fun ExperienceSafetyBanner(advisory: TravelAdvisoryDto, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val uriHandler = LocalUriHandler.current
    val accent = advisory.level.accent()
    val warning = advisory.level != TravelAdvisoryLevel.NO_WARNING
    Surface(
        modifier.fillMaxWidth().testTag("experience-safety-${advisory.level.name.lowercase()}"),
        shape = RoundedCornerShape(16.dp),
        color = accent.copy(alpha = if (warning) 0.16f else 0.06f),
        border = if (warning) BorderStroke(1.dp, accent.copy(alpha = 0.7f)) else null,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(StatIcons.Shield, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                Text(strings.text(UiTextExperience.SAFETY_TITLE), style = MaterialTheme.typography.labelLarge, color = accent)
            }
            // An old/unqualified snapshot is not a current source claim. Keep
            // its caution styling and link, but lead with the qualification.
            Text(
                strings.text(if (advisory.stale) UiTextExperience.SAFETY_OUTDATED else UiTextExperience.safetyKey(advisory.level)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (warning) FontWeight.SemiBold else FontWeight.Normal,
            )
            if (advisory.stale) {
                UiTextExperience.recordedSafetyKey(advisory.level)?.let {
                    Text(strings.text(it), style = MaterialTheme.typography.bodySmall, color = accent)
                }
            }
            Text(
                strings.text(UiTextExperience.SAFETY_CHECKED, advisory.checkedOn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            TextButton(
                onClick = { runCatching { uriHandler.openUri(advisory.sourceUrl) } },
                modifier = Modifier.heightIn(min = 48.dp).testTag("experience-safety-source"),
            ) { Text(strings.text(UiTextExperience.SAFETY_SOURCE)) }
        }
    }
}
