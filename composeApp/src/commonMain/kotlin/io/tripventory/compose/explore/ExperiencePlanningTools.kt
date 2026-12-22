package io.tripventory.compose.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.PersonalSightWeights
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ConstraintFit
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.SeasonTimingVerdict
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.admissionFit
import io.tripventory.shared.experience.durationFit
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.experience.optimizeVisit

/** On-demand planning drawers; no live weather or booking availability is implied. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperiencePlanningTools(
    guide: ExperienceGuideDto,
    score: SightScore?,
    currentMonth: Int,
    exploreStore: ExploreStateStore?,
) {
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
        bestMonths = variant.bestMonths,
        avoidMonths = variant.avoidMonths,
        bestTimeOfDay = variant.bestTimeOfDay,
        typicalDuration = variant.typicalDuration,
        reliability = variant.reliability,
        signatureExperience = variant.signatureExperience,
        proTip = variant.proTip,
        bestViewpoint = variant.bestViewpoint,
        stale = false,
        factors = variant.factors,
        variants = emptyList(),
    )

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ExperienceDrawer(
            title = strings.text(UiTextExperience.OPTIMIZER),
            icon = StatIcons.CalendarMonth,
            expanded = optimizing,
            tag = "experience-optimizer-toggle",
            onToggle = {
                if (optimizing) focus.clearFocus(force = true)
                optimizing = !optimizing
            },
        ) {
            if (guide.variants.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = selectedVariant == null,
                        onClick = { selectedVariant = null },
                        label = { Text(strings.text(UiTextExperience.VARIANT_OVERVIEW)) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    )
                    guide.variants.forEach { item ->
                        FilterChip(
                            selected = selectedVariant == item.variantId,
                            onClick = { selectedVariant = item.variantId },
                            label = { Text(strings.text(UiTextExperience.variantKey(item.kind))) },
                            modifier = Modifier.heightIn(min = 48.dp),
                        )
                    }
                }
            }
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceSeasonChart(scoped, selected = selectedMonth, currentMonth = currentMonth) { selectedMonth = it }

            val verdictAccent = when (plan.timing) {
                SeasonTimingVerdict.PEAK_WINDOW -> TripventorySemanticColors.success
                SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> TripventorySemanticColors.warning
                else -> MaterialTheme.colorScheme.primary
            }
            val verdictIcon = when (plan.timing) {
                SeasonTimingVerdict.PEAK_WINDOW -> StatIcons.CheckCircle
                SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> StatIcons.Info
                else -> StatIcons.CalendarMonth
            }
            Surface(
                modifier = Modifier.fillMaxWidth().testTag("experience-optimizer-verdict"),
                shape = RoundedCornerShape(14.dp),
                color = verdictAccent.copy(alpha = 0.12f),
            ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(
                            Modifier.size(32.dp).background(verdictAccent.copy(alpha = 0.2f), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(verdictIcon, contentDescription = null, tint = verdictAccent, modifier = Modifier.size(18.dp))
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                strings.text(UiTextExperience.timingKey(plan.timing)),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = verdictAccent,
                                modifier = Modifier.testTag("experience-optimizer-timing-title"),
                            )
                            Text(
                                strings.shortMonthName(selectedMonth),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // Keep the verdict title full-width on phones and in longer translations.
                    if (!scoped.stale) scoped.bestTimeOfDay?.let { tod ->
                        Surface(
                            modifier = Modifier.padding(start = 42.dp).testTag("experience-optimizer-best-time"),
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        ) {
                            Text(
                                "${strings.text(UiTextExperience.BEST_TIME)}: ${strings.text(UiTextExperience.timeOfDayKey(tod))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    if (variant != null) {
                        variant.proTip?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    if (plan.keyConditions.isNotEmpty()) {
                        ConditionChipRow(plan.keyConditions)
                    }
                }
            }
        }

        ExperienceDrawer(
            title = strings.text(UiTextExperience.PERSONAL_FIT),
            icon = StatIcons.Favorite,
            expanded = fitting,
            tag = "experience-fit-toggle",
            badge = interests.takeIf { it.isNotEmpty() }?.let { strings.integer(it.size.toLong()) },
            onToggle = {
                if (fitting) focus.clearFocus(force = true)
                fitting = !fitting
            },
        ) {
            if (interests.isEmpty()) {
                Text(
                    strings.text(UiTextExperience.PERSONAL_FIT_EMPTY),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                val rawWeights = (0..4).map { index ->
                    (interests.sumOf { it.rawImportance[index] } * 2 + interests.size) / (2 * interests.size)
                }
                val normalizedWeights = PersonalSightWeights.normalize(rawWeights)
                fit.personalScoreTenths?.let { tenths ->
                    PersonalFitGaugeCard(
                        personalTenths = tenths,
                        baselineScore = score,
                        weights = normalizedWeights,
                    )
                }
                if (fit.advisories.isNotEmpty()) {
                    ConditionChipRow(fit.advisories)
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))

            Text(strings.text(UiTextExperience.AVAILABLE_TIME), style = MaterialTheme.typography.labelLarge)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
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
                val timeFit = scoped.durationFit(available)
                val typical = scoped.typicalDuration?.takeUnless { scoped.stale }
                if (typical != null) {
                    ConstraintDurationVisualBar(typical = typical, budgetMinutes = available, fit = timeFit)
                }
                ConstraintStatusPill(
                    fit = timeFit,
                    text = strings.text(UiTextExperience.constraintKey(timeFit)),
                    tag = "experience-time-fit-result",
                )
            }

            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val budgetField: @Composable (Modifier) -> Unit = { mod ->
                    OutlinedTextField(
                        value = priceBudget,
                        onValueChange = { input -> if (input.length <= 9 && input.all { it in '0'..'9' }) priceBudget = input },
                        label = {
                            Text(
                                strings.text(UiTextExperience.ADMISSION_BUDGET),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        singleLine = true,
                        modifier = mod.testTag("experience-admission-budget"),
                    )
                }
                val currencyField: @Composable (Modifier) -> Unit = { mod ->
                    OutlinedTextField(
                        value = budgetCurrency,
                        onValueChange = { input -> if (input.length <= 3 && input.all { it.isLetter() }) budgetCurrency = input.uppercase() },
                        label = {
                            Text(
                                strings.text(UiTextExperience.CURRENCY_CODE),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        singleLine = true,
                        modifier = mod,
                    )
                }
                if (maxWidth >= 480.dp) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        budgetField(Modifier.weight(1f))
                        currencyField(Modifier.width(196.dp))
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        budgetField(Modifier.fillMaxWidth())
                        currencyField(Modifier.widthIn(min = 196.dp).fillMaxWidth(0.65f))
                    }
                }
            }
            priceBudget.toLongOrNull()?.takeIf { budgetCurrency.matches(Regex("[A-Z]{3}")) }?.let { budget ->
                val priceFit = scoped.admissionFit(budget, budgetCurrency)
                ConstraintStatusPill(
                    fit = priceFit,
                    text = strings.text(UiTextExperience.constraintKey(priceFit)),
                    tag = "experience-price-fit-result",
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConditionChipRow(factors: List<ExperienceFactorDto>) {
    val strings = LocalUiStrings.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        factors.forEach { factor ->
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ExperienceGlyphs.factor(factor.code),
                        contentDescription = null,
                        tint = TripventorySemanticColors.warning,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        strings.text(UiTextExperience.factorKey(factor.code)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
        }
    }
}

@Composable
private fun ConstraintStatusPill(fit: ConstraintFit, text: String, tag: String) {
    val accent = constraintTint(fit)
    val icon = when (fit) {
        ConstraintFit.WITHIN -> StatIcons.CheckCircle
        ConstraintFit.MAY_EXCEED, ConstraintFit.EXCEEDS -> StatIcons.Info
        ConstraintFit.UNKNOWN -> StatIcons.Info
    }
    Surface(
        modifier = Modifier.testTag(tag),
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.14f),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, color = accent, fontWeight = FontWeight.SemiBold)
        }
    }
}
