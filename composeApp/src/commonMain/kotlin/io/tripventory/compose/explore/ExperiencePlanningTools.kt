package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.experience.optimizeVisit

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceMonthPicker(selected: Int, onSelect: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        (1..12).forEach { month ->
            FilterChip(
                selected = selected == month,
                onClick = { onSelect(month) },
                label = { Text(strings.shortMonthName(month)) },
                modifier = Modifier.heightIn(min = 48.dp).testTag("experience-month-$month"),
            )
        }
    }
}

/** On-demand planning; no live weather or booking availability is implied. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperiencePlanningTools(guide: ExperienceGuideDto, score: SightScore?, currentMonth: Int) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var optimizing by remember(guide.attractionId) { mutableStateOf(false) }
    var selectedMonth by remember(guide.attractionId, currentMonth) { mutableStateOf(currentMonth) }
    var selectedVariant by remember(guide.attractionId) { mutableStateOf<String?>(null) }
    var fitting by remember(guide.attractionId) { mutableStateOf(false) }
    var interests by remember(guide.attractionId) { mutableStateOf(emptySet<TravelerInterestPreset>()) }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
            onClick = { if (optimizing) focus.clearFocus(force = true); optimizing = !optimizing },
            modifier = Modifier.heightIn(min = 48.dp).testTag("experience-optimizer-toggle"),
        ) { Text(strings.text("experience.optimizer")) }
        if (optimizing) {
            if (guide.variants.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedVariant == null, onClick = { selectedVariant = null },
                        label = { Text(strings.text(UiTextExperience.TITLE)) }, modifier = Modifier.heightIn(min = 48.dp))
                    guide.variants.forEach { variant ->
                        FilterChip(
                            selected = selectedVariant == variant.variantId,
                            onClick = { selectedVariant = variant.variantId },
                            label = { Text(strings.text("experience.variant.${variant.kind.name.lowercase()}")) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            val variant = guide.variants.find { it.variantId == selectedVariant }
            val scoped = if (variant == null) guide else guide.copy(
                bestMonths = variant.bestMonths, avoidMonths = variant.avoidMonths,
                bestTimeOfDay = variant.bestTimeOfDay, typicalDuration = variant.typicalDuration,
                reliability = variant.reliability, signatureExperience = variant.signatureExperience,
                proTip = variant.proTip, bestViewpoint = variant.bestViewpoint,
                stale = false, factors = variant.factors, variants = emptyList(),
            )
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceMonthPicker(selectedMonth) { selectedMonth = it }
            Text(strings.text("experience.timing.${plan.timing.name.lowercase()}"), style = MaterialTheme.typography.titleSmall)
            if (!scoped.stale) scoped.bestTimeOfDay?.let {
                Text(strings.text(UiTextExperience.BEST_TIME) + ": " + strings.text(UiTextExperience.timeOfDayKey(it)))
            }
            if (variant != null) variant.proTip?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            plan.keyConditions.forEach { condition ->
                Text("• " + strings.text(UiTextExperience.factorKey(condition.code)) +
                    (condition.detail?.let { ": $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
            }
        }

        TextButton(
            onClick = { if (fitting) focus.clearFocus(force = true); fitting = !fitting },
            modifier = Modifier.heightIn(min = 48.dp).testTag("experience-fit-toggle"),
        ) { Text(strings.text("experience.personal_fit")) }
        if (fitting) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TravelerInterestPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset in interests,
                        onClick = { interests = if (preset in interests) interests - preset else interests + preset },
                        label = { Text(strings.text("experience.interest.${preset.name.lowercase()}")) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-interest-${preset.name.lowercase()}"),
                    )
                }
            }
            if (interests.isNotEmpty()) {
                val fit = ExperienceFitEvaluator.evaluateCombined(interests, score, guide)
                fit.personalScoreTenths?.let {
                    Text(strings.text("experience.personal_score", strings.decimal(it / 10.0, 1)), style = MaterialTheme.typography.titleSmall)
                }
                fit.advisories.forEach { factor ->
                    Text("• " + strings.text(UiTextExperience.factorKey(factor.code)) +
                        (factor.detail?.let { ": $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}
