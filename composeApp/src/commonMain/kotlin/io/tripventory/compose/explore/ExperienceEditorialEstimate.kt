package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.EstimatedExperienceProfileDto

/** Editorial guide copy and planning hints, always under a label that says nobody has verified them. */
@Composable
internal fun ExperienceEditorialEstimate(estimate: EstimatedExperienceProfileDto) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("experience-editorial-estimate"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text("experience.editorial_estimate"), style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        estimate.about?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("place-experience-estimate-about")) }
        estimate.viewpoint?.let {
            ExperienceCalloutRow(StatIcons.Place, strings.text(UiTextExperience.BEST_VIEWPOINT), it,
                MaterialTheme.colorScheme.primary, "place-experience-estimate-viewpoint")
        }
        estimate.proTip?.let {
            ExperienceCalloutRow(StatIcons.Info, strings.text(UiTextExperience.PRO_TIP), it,
                TripventorySemanticColors.achievement, "place-experience-estimate-tip")
        }
        ExperienceFactorGrid(estimate.factors, strings, tag = "experience-editorial-factor-grid")
        estimate.duration?.let { DurationTelemetryTile(it, tag = "place-experience-estimate-timing") }
        if (estimate.bestMonths.isNotEmpty()) Text(strings.text(UiTextExperience.BEST_MONTHS) + ": " + formatMonthRanges(estimate.bestMonths, strings))
        if (estimate.avoidMonths.isNotEmpty()) Text(strings.text(UiTextExperience.AVOID_MONTHS) + ": " + formatMonthRanges(estimate.avoidMonths, strings))
        estimate.bestTimeOfDay?.let { Text(strings.text(UiTextExperience.BEST_TIME) + ": " + strings.text(UiTextExperience.timeOfDayKey(it))) }
        estimate.reliability?.let { Text(strings.text(UiTextExperience.RELIABILITY_LABEL) + ": " + strings.text(UiTextExperience.reliabilityKey(it))) }
        estimate.detourWorthiness?.let { Text(strings.text(UiTextExperience.detourKey(it))) }
    }
}
