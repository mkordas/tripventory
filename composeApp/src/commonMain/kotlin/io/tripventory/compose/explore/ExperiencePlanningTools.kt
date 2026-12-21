package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import io.tripventory.shared.experience.durationFit
import io.tripventory.shared.experience.admissionFit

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
internal fun ExperiencePlanningTools(guide: ExperienceGuideDto, score: SightScore?, currentMonth: Int, exploreStore: ExploreStateStore?) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var optimizing by remember(guide.attractionId) { mutableStateOf(false) }
    var selectedMonth by remember(guide.attractionId, currentMonth) { mutableStateOf(currentMonth) }
    var selectedVariant by remember(guide.attractionId) { mutableStateOf<String?>(null) }
    var fitting by remember(guide.attractionId) { mutableStateOf(false) }
    var interests by remember(guide.attractionId, exploreStore) { mutableStateOf(exploreStore?.experienceInterests().orEmpty()) }
    var timeBudget by remember(guide.attractionId) { mutableStateOf<Int?>(null) }
    var priceBudget by remember(guide.attractionId) { mutableStateOf("") }
    var budgetCurrency by remember(guide.attractionId) { mutableStateOf("EUR") }

    val variant = guide.variants.find { it.variantId == selectedVariant }
    val scoped = if (variant == null) guide else guide.copy(
        bestMonths = variant.bestMonths, avoidMonths = variant.avoidMonths,
        bestTimeOfDay = variant.bestTimeOfDay, typicalDuration = variant.typicalDuration,
        reliability = variant.reliability, signatureExperience = variant.signatureExperience,
        proTip = variant.proTip, bestViewpoint = variant.bestViewpoint,
        stale = false, factors = variant.factors, variants = emptyList(),
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
            onClick = { if (optimizing) focus.clearFocus(force = true); optimizing = !optimizing },
            modifier = Modifier.heightIn(min = 48.dp).testTag("experience-optimizer-toggle"),
        ) { Text(strings.text(UiTextExperience.OPTIMIZER)) }
        if (optimizing) {
            if (guide.variants.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = selectedVariant == null, onClick = { selectedVariant = null },
                        label = { Text(strings.text(UiTextExperience.TITLE)) }, modifier = Modifier.heightIn(min = 48.dp))
                    guide.variants.forEach { variant ->
                        FilterChip(
                            selected = selectedVariant == variant.variantId,
                            onClick = { selectedVariant = variant.variantId },
                            label = { Text(strings.text(UiTextExperience.variantKey(variant.kind))) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceMonthPicker(selectedMonth) { selectedMonth = it }
            Text(strings.text(UiTextExperience.timingKey(plan.timing)), style = MaterialTheme.typography.titleSmall)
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
        ) { Text(strings.text(UiTextExperience.PERSONAL_FIT)) }
        if (fitting) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TravelerInterestPreset.entries.forEach { preset ->
                    FilterChip(
                        selected = preset in interests,
                        onClick = {
                            interests = if (preset in interests) interests - preset else interests + preset
                            exploreStore?.saveExperienceInterests(interests)
                        },
                        label = { Text(strings.text(UiTextExperience.interestKey(preset))) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-interest-${preset.name.lowercase()}"),
                    )
                }
            }
            if (interests.isNotEmpty()) {
                val fit = ExperienceFitEvaluator.evaluateCombined(interests, score, scoped)
                fit.personalScoreTenths?.let {
                    Text(strings.text(UiTextExperience.PERSONAL_SCORE, strings.decimal(it / 10.0, 1)), style = MaterialTheme.typography.titleSmall)
                }
                fit.advisories.forEach { factor ->
                    Text("• " + strings.text(UiTextExperience.factorKey(factor.code)) +
                        (factor.detail?.let { ": $it" } ?: ""), style = MaterialTheme.typography.bodySmall)
                }
            }

            Text(strings.text(UiTextExperience.AVAILABLE_TIME), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(60, 120, 240).forEach { minutes ->
                    FilterChip(
                        selected = timeBudget == minutes,
                        onClick = { timeBudget = if (timeBudget == minutes) null else minutes },
                        label = { Text(strings.text(UiTextExperience.DURATION_MINUTES, minutes)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                }
            }
            timeBudget?.let { available ->
                Text(strings.text(UiTextExperience.constraintKey(scoped.durationFit(available))), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = priceBudget,
                onValueChange = { input -> if (input.length <= 9 && input.all { it in '0'..'9' }) priceBudget = input },
                label = { Text(strings.text(UiTextExperience.ADMISSION_BUDGET)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = budgetCurrency,
                onValueChange = { input -> if (input.length <= 3 && input.all { it.isLetter() }) budgetCurrency = input.uppercase() },
                label = { Text(strings.text(UiTextExperience.CURRENCY_CODE)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            priceBudget.toLongOrNull()?.takeIf { budgetCurrency.matches(Regex("[A-Z]{3}")) }?.let { budget ->
                Text(strings.text(UiTextExperience.constraintKey(scoped.admissionFit(budget, budgetCurrency))), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
