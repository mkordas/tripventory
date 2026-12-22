package io.tripventory.compose.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.PersonalSightWeights
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ConstraintFit
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.SeasonTimingVerdict
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.durationFit
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.experience.optimizeVisit

private fun interestIcon(preset: TravelerInterestPreset): ImageVector = when (preset) {
    TravelerInterestPreset.SPECTACLE_FIRST -> ExperienceGlyphs.Camera
    TravelerInterestPreset.RARE_AND_UNIQUE -> StatIcons.Diamond
    TravelerInterestPreset.DEEP_STORY -> StatIcons.Info
    TravelerInterestPreset.CALM_ATMOSPHERE -> StatIcons.Landscape
    TravelerInterestPreset.SMOOTH_LOGISTICS -> StatIcons.Timer
    TravelerInterestPreset.EASY_ACCESS -> StatIcons.Navigation
}

/** On-demand planning rows intended to sit inside an [ExperienceDrawerGroup]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperiencePlanningDrawerRows(
    guide: ExperienceGuideDto,
    score: SightScore?,
    currentMonth: Int,
    exploreStore: ExploreStateStore?,
    showTopDivider: Boolean,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var optimizing by remember(guide.attractionId) { mutableStateOf(false) }
    var selectedMonth by remember(guide.attractionId, currentMonth) { mutableStateOf(currentMonth) }
    var selectedVariant by remember(guide.attractionId) { mutableStateOf<String?>(null) }
    var fitting by remember(guide.attractionId) { mutableStateOf(false) }
    var interests by remember(guide.attractionId, exploreStore) { mutableStateOf(exploreStore?.experienceInterests().orEmpty()) }
    var timeBudget by remember(guide.attractionId) { mutableStateOf<Int?>(null) }
    var priceCap by remember(guide.attractionId) { mutableStateOf<AdmissionPriceTier?>(null) }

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
    val resolvedPrice = remember(scoped, guide, strings.language.code) {
        resolveAdmissionPriceTier(scoped, strings) ?: resolveAdmissionPriceTier(guide, strings)
    }

    ExperienceDrawerRow(
        title = strings.text(UiTextExperience.OPTIMIZER),
        icon = StatIcons.CalendarMonth,
        expanded = optimizing,
        tag = "experience-optimizer-toggle",
        showTopDivider = showTopDivider,
        onToggle = {
            if (optimizing) focus.clearFocus(force = true)
            optimizing = !optimizing
        },
    ) {
        if (guide.variants.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ExperiencePill(
                    label = strings.text(UiTextExperience.VARIANT_OVERVIEW),
                    selected = selectedVariant == null,
                    onClick = { selectedVariant = null },
                )
                guide.variants.forEach { item ->
                    ExperiencePill(
                        label = strings.text(UiTextExperience.variantKey(item.kind)),
                        selected = selectedVariant == item.variantId,
                        onClick = { selectedVariant = item.variantId },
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
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(
                        Modifier.size(30.dp).background(verdictAccent.copy(alpha = 0.2f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(verdictIcon, contentDescription = null, tint = verdictAccent, modifier = Modifier.size(16.dp))
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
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
                        modifier = Modifier.padding(start = 40.dp).testTag("experience-optimizer-best-time"),
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    ) {
                        Text(
                            "${strings.text(UiTextExperience.BEST_TIME)}: ${strings.text(UiTextExperience.timeOfDayKey(tod))}",
                            style = MaterialTheme.typography.labelSmall,
                            fontSize = 10.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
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

    ExperienceDrawerRow(
        title = strings.text(UiTextExperience.PERSONAL_FIT),
        icon = StatIcons.Favorite,
        expanded = fitting,
        tag = "experience-fit-toggle",
        badge = interests.takeIf { it.isNotEmpty() }?.let { strings.integer(it.size.toLong()) },
        showTopDivider = true,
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
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            TravelerInterestPreset.entries.forEach { preset ->
                ExperiencePill(
                    label = strings.text(UiTextExperience.interestKey(preset)),
                    selected = preset in interests,
                    icon = interestIcon(preset),
                    onClick = {
                        interests = if (preset in interests) interests - preset else interests + preset
                        exploreStore?.saveExperienceInterests(interests)
                    },
                    modifier = Modifier.testTag("experience-interest-${preset.name.lowercase()}"),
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

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f))

        Text(strings.text(UiTextExperience.AVAILABLE_TIME), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.SemiBold)
        ExperienceSegmentedBar(
            options = listOf(60, 120, 240),
            selectedOption = timeBudget,
            label = { minutes -> strings.text(UiTextExperience.DURATION_MINUTES, minutes) },
            tag = { minutes -> "experience-time-budget-$minutes" },
            onSelect = { minutes -> timeBudget = if (timeBudget == minutes) null else minutes },
        )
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

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                strings.text(UiTextExperience.factorKey(ExperienceFactorCode.ADMISSION_PRICE)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontWeight = FontWeight.SemiBold,
            )
            resolvedPrice?.exactLabel?.let { exact ->
                Text(exact, style = MaterialTheme.typography.labelSmall, fontSize = 10.sp, color = MaterialTheme.colorScheme.primary)
            }
        }
        ExperienceSegmentedBar(
            options = AdmissionPriceTier.entries,
            selectedOption = priceCap,
            label = { it.label },
            tag = { "experience-price-tier-${it.name.lowercase()}" },
            onSelect = { tier -> priceCap = if (priceCap == tier) null else tier },
        )
        priceCap?.let { selected ->
            val priceFit = priceTierFit(resolvedPrice?.tier, selected)
            ConstraintStatusPill(
                fit = priceFit,
                text = strings.text(UiTextExperience.constraintKey(priceFit)),
                tag = "experience-price-fit-result",
            )
        }
    }
}

@Composable
internal fun ExperiencePlanningTools(
    guide: ExperienceGuideDto,
    score: SightScore?,
    currentMonth: Int,
    exploreStore: ExploreStateStore?,
) {
    ExperienceDrawerGroup {
        ExperiencePlanningDrawerRows(guide, score, currentMonth, exploreStore, showTopDivider = false)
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
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ExperienceGlyphs.factor(factor.code),
                        contentDescription = null,
                        tint = TripventorySemanticColors.warning,
                        modifier = Modifier.size(13.dp),
                    )
                    Text(
                        strings.text(UiTextExperience.factorKey(factor.code)),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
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
            Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(14.dp))
            Text(text, style = MaterialTheme.typography.labelSmall, fontSize = 11.sp, color = accent, fontWeight = FontWeight.SemiBold)
        }
    }
}
