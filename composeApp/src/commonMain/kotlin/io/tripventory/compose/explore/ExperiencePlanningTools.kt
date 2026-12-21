package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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

/** On-demand planning; no live weather or booking availability is implied. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperiencePlanningTools(guide: ExperienceGuideDto, score: SightScore?, currentMonth: Int, exploreStore: ExploreStateStore?,
    optimizing: Boolean, onToggleOptimizer: () -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current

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

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExperienceDisclosure(strings.text(UiTextExperience.OPTIMIZER), io.tripventory.compose.StatIcons.CalendarMonth, optimizing, "experience-optimizer-toggle") {
            if (optimizing) focus.clearFocus(force = true)
            onToggleOptimizer()
        }
        if ((optimizing || fitting) && guide.variants.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = selectedVariant == null, onClick = { selectedVariant = null },
                    label = { Text(strings.text(UiTextExperience.TITLE)) }, modifier = Modifier.heightIn(min = 48.dp).testTag("experience-variant-default"))
                guide.variants.forEach { variant ->
                    FilterChip(
                        selected = selectedVariant == variant.variantId,
                        onClick = { selectedVariant = variant.variantId },
                        label = { Text(strings.text(UiTextExperience.variantKey(variant.kind))) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-variant-${variant.variantId}"),
                    )
                }
            }
        }
        if (optimizing) {
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceSeasonChart(scoped, selectedMonth) { selectedMonth = it }
            Text(strings.text(UiTextExperience.timingKey(plan.timing)), style = MaterialTheme.typography.titleSmall)
            if (!scoped.stale) scoped.bestTimeOfDay?.let {
                Text(strings.text(UiTextExperience.BEST_TIME) + ": " + strings.text(UiTextExperience.timeOfDayKey(it)))
            }
            if (variant != null) variant.proTip?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            plan.keyConditions.forEach { condition ->
                Text("• " + strings.text(UiTextExperience.factorKey(condition.code)), style = MaterialTheme.typography.bodySmall)
            }
        }

        ExperienceDisclosure(strings.text(UiTextExperience.PERSONAL_FIT), io.tripventory.compose.StatIcons.Favorite, fitting, "experience-fit-toggle") {
            if (fitting) focus.clearFocus(force = true)
            fitting = !fitting
        }
        if (fitting) {
            if (interests.isEmpty()) Text(strings.text(UiTextExperience.PERSONAL_FIT_EMPTY), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
                    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(strings.text(UiTextExperience.PERSONAL_SCORE, strings.decimal(it / 10.0, 1)), style = MaterialTheme.typography.titleLarge)
                            Surface(Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(5.dp)) {
                                Box { Surface(Modifier.fillMaxWidth((it / 100f).coerceIn(0f, 1f)).height(8.dp), color = MaterialTheme.colorScheme.primary, shape = RoundedCornerShape(5.dp)) {} }
                            }
                        }
                    }
                }
                fit.advisories.forEach { factor ->
                    Text("• " + strings.text(UiTextExperience.factorKey(factor.code)), style = MaterialTheme.typography.bodySmall)
                }
            }

            Text(strings.text(UiTextExperience.AVAILABLE_TIME), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(60, 120, 240).forEach { minutes ->
                    FilterChip(
                        selected = timeBudget == minutes,
                        onClick = { timeBudget = if (timeBudget == minutes) null else minutes },
                        label = { Text(strings.text(UiTextExperience.DURATION_MINUTES, minutes)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("experience-time-budget-$minutes"),
                    )
                }
            }
            timeBudget?.let { available ->
                Text(strings.text(UiTextExperience.constraintKey(scoped.durationFit(available))), modifier = Modifier.testTag("experience-time-fit-result"), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedTextField(
                value = priceBudget,
                onValueChange = { input -> if (input.length <= 9 && input.all { it in '0'..'9' }) priceBudget = input },
                label = { Text(strings.text(UiTextExperience.ADMISSION_BUDGET)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("experience-admission-budget"),
            )
            OutlinedTextField(
                value = budgetCurrency,
                onValueChange = { input -> if (input.length <= 3 && input.all { it.isLetter() }) budgetCurrency = input.uppercase() },
                label = { Text(strings.text(UiTextExperience.CURRENCY_CODE)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            priceBudget.toLongOrNull()?.takeIf { budgetCurrency.matches(Regex("[A-Z]{3}")) }?.let { budget ->
                Text(strings.text(UiTextExperience.constraintKey(scoped.admissionFit(budget, budgetCurrency))), modifier = Modifier.testTag("experience-price-fit-result"), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
