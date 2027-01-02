package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ConstraintFit
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.admissionFit
import io.tripventory.shared.experience.durationFit
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.experience.optimizeVisit
import io.tripventory.shared.experience.SeasonTimingVerdict
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.PersonalSightWeights
import androidx.compose.ui.graphics.vector.ImageVector

@Composable
internal fun ChoicePill(
    label: String, chosen: Boolean, tag: String, modifier: Modifier = Modifier,
    segmented: Boolean = false, fill: Boolean = false, accessibilityLabel: String? = null,
    icon: ImageVector? = null, enabled: Boolean = true,
    stableSelectionLayout: Boolean = false, onPick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val compactText = LocalDensity.current.fontScale <= 1.3f
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .widthIn(min = 48.dp)
            .testTag(tag)
            .semantics(mergeDescendants = true) { accessibilityLabel?.let { contentDescription = it } }
            .selectable(
                selected = chosen,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onPick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(50),
            color = when {
                !enabled -> scheme.surfaceContainerLow.copy(alpha = 0.45f)
                chosen && segmented -> scheme.primaryContainer
                chosen -> scheme.primary.copy(alpha = 0.22f)
                segmented -> Color.Transparent
                else -> scheme.surfaceContainerLow
            },
            border = if (segmented && !chosen) null else androidx.compose.foundation.BorderStroke(
                1.dp, when {
                    !enabled -> scheme.outlineVariant.copy(alpha = 0.22f)
                    chosen -> scheme.primary.copy(alpha = 0.72f)
                    else -> scheme.outlineVariant.copy(alpha = 0.45f)
                }),
            modifier = (if (segmented || fill) Modifier.fillMaxWidth() else Modifier)
                .clip(RoundedCornerShape(50))
                .indication(interactionSource, LocalIndication.current),
        ) {
            Row(
                Modifier.padding(horizontal = if (segmented) 8.dp else 10.dp, vertical = 7.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (!segmented && ((!stableSelectionLayout && chosen) || icon != null)) {
                    Icon(
                        if (chosen && !stableSelectionLayout) StatIcons.Check else requireNotNull(icon),
                        null,
                        Modifier.size(14.dp),
                        tint = when {
                            !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.42f)
                            chosen -> scheme.primary
                            else -> scheme.onSurfaceVariant
                        },
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    label,
                    // Use the full segment at large type so rounding an intrinsic
                    // glyph width cannot clip the last fraction of a pixel.
                    modifier = if (segmented && !compactText) Modifier.fillMaxWidth() else Modifier,
                    style = MaterialTheme.typography.labelMedium,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    fontWeight = if (chosen && !stableSelectionLayout) FontWeight.Bold else FontWeight.Medium,
                    color = when {
                        !enabled -> scheme.onSurfaceVariant.copy(alpha = 0.42f)
                        chosen -> scheme.onSurface
                        else -> scheme.onSurfaceVariant
                    },
                    maxLines = if (compactText) 1 else Int.MAX_VALUE,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun Segments(
    options: List<Pair<String, String>>, selected: String?, prefix: String,
    minimum: Int = 64, enabled: Boolean = true,
    accessibilityLabel: ((String, String) -> String?)? = null, choose: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val capacity = (effectiveWidth / minimum).toInt().coerceIn(1, options.size)
        val columns = if (capacity == 2 && options.size == 3) 1 else capacity
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.chunked(columns).forEach { line ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (enabled) 1f else 0.45f),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        line.forEach { (id, label) ->
                            ChoicePill(
                                label = label,
                                chosen = selected == id,
                                tag = "$prefix-$id",
                                modifier = Modifier.weight(1f),
                                segmented = true,
                                enabled = enabled,
                                accessibilityLabel = accessibilityLabel?.invoke(id, label),
                            ) { choose(id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConditionLine(factor: ExperienceFactorDto) {
    val strings = LocalUiStrings.current
    val readout = experienceFactorReadout(factor, strings)
    val inactive = factor.factState == FactorFactState.ABSENT || factor.factState == FactorFactState.NOT_APPLICABLE ||
        (!readout.showImpact && factor.factState == null && factor.measurement == null)
    val accent = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else
        polarityAccent(factor.polarity, factor.severity, MaterialTheme.colorScheme.onSurfaceVariant)
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(ExperienceGlyphs.factor(factor.code), null, Modifier.size(16.dp), tint = accent)
        Text(
            readout.title,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            readout.value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = accent,
        )
    }
}

/** On-demand planning; no live weather or booking availability is implied. */
private fun ExperienceVariantDto.hasSeason() = bestMonths.isNotEmpty() || avoidMonths.isNotEmpty()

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
    var localInterests by remember(guide.attractionId, exploreStore) { mutableStateOf(emptySet<TravelerInterestPreset>()) }
    var localConstraints by remember(guide.attractionId, exploreStore) { mutableStateOf(ExperienceFitConstraints()) }
    val interests = exploreStore?.personalInterests?.collectAsState()?.value ?: localInterests
    val constraints = exploreStore?.personalConstraints?.collectAsState()?.value ?: localConstraints

    val variant = guide.variants.find { it.variantId == selectedVariant }
    val scoped = if (variant == null) guide else guide.copy(
        // A variant without its own season shares the place's season.
        bestMonths = if (variant.hasSeason()) variant.bestMonths else guide.bestMonths,
        avoidMonths = if (variant.hasSeason()) variant.avoidMonths else guide.avoidMonths,
        bestTimeOfDay = variant.bestTimeOfDay, typicalDuration = variant.typicalDuration, multiDayDuration = variant.multiDayDuration,
        reliability = variant.reliability, signatureExperience = variant.signatureExperience,
        proTip = variant.proTip, bestViewpoint = variant.bestViewpoint,
        stale = false, factors = variant.factors, variants = emptyList(), estimatedProfile = null,
    )

    val variantBar: @Composable () -> Unit = {
        if (guide.variants.isNotEmpty()) {
            Segments(listOf("default" to strings.text(UiTextExperience.VARIANT_OVERVIEW)) +
                guide.variants.map { it.variantId to experienceVariantTitle(it, strings) },
                variant?.variantId ?: "default", "experience-variant", minimum = 94) { id ->
                selectedVariant = id.takeUnless { it == "default" }
            }
        }
    }
    if (guide.variants.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ExperienceDisclosure(strings.text(UiTextExperience.OPTIMIZER), StatIcons.CalendarMonth, optimizing,
        "experience-optimizer-toggle", strings.shortMonthName(selectedMonth)) {
        if (optimizing) focus.clearFocus(force = true)
        onToggleOptimizer()
    }
    if (optimizing) {
        Column(Modifier.fillMaxWidth().padding(12.dp).testTag("experience-optimizer-content"), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            variantBar()
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceSeasonChart(scoped, selected = selectedMonth, currentMonth = currentMonth) { selectedMonth = it }
            VisitColumns(
                first = {
                    val accent = when (plan.timing) {
                        SeasonTimingVerdict.PEAK_WINDOW -> TripventorySemanticColors.success
                        SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> TripventorySemanticColors.warning
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                    val icon = when (plan.timing) {
                        SeasonTimingVerdict.PEAK_WINDOW -> StatIcons.CheckCircle
                        SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> StatIcons.Info
                        else -> StatIcons.CalendarMonth
                    }
                    Surface(
                        Modifier.fillMaxWidth().testTag("experience-optimizer-verdict"),
                        shape = RoundedCornerShape(16.dp),
                        color = accent.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, accent.copy(alpha = 0.24f)),
                    ) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(icon, null, Modifier.size(18.dp), tint = accent)
                                Text(strings.text(UiTextExperience.timingKey(plan.timing)), Modifier.weight(1f).testTag("experience-optimizer-timing-title"),
                                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = accent)
                            }
                            plan.keyConditions.forEach { ConditionLine(it) }
                        }
                    }
                },
                second = {
                    if (!scoped.stale) scoped.bestTimeOfDay?.let { ExperienceDaypartChart(it) }
                    variant?.proTip?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                },
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    val activeFitCount = interests.size +
        (if (constraints.maxMinutes != null) 1 else 0) +
        (if (constraints.admissionBudgetMajor != null && constraints.admissionCurrency != null) 1 else 0)
    ExperienceDisclosure(strings.text(UiTextExperience.PERSONAL_FIT), StatIcons.Favorite, fitting,
        "experience-fit-toggle", activeFitCount.takeIf { it > 0 }?.toString()) {
        if (fitting) focus.clearFocus(force = true)
        fitting = !fitting
    }
    if (fitting) {
        Column(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 10.dp).testTag("experience-fit-content"),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!optimizing) variantBar()
            else variant?.let { Text(experienceVariantTitle(it, strings), style = MaterialTheme.typography.titleSmall) }
            if (interests.isEmpty()) Text(strings.text(UiTextExperience.PERSONAL_FIT_EMPTY), style = MaterialTheme.typography.bodySmall)
            val fit = if (interests.isEmpty()) null else ExperienceFitEvaluator.evaluateCombined(interests, score, scoped)
            Column(Modifier.fillMaxWidth().testTag("experience-fit-summary"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ExperienceInterestGrid(interests) { preset ->
                    val updated = toggleExperienceInterest(exploreStore?.personalInterests?.value ?: localInterests, preset, focus, exploreStore)
                    if (exploreStore == null) localInterests = updated
                }
                fit?.personalScoreTenths?.let {
                    val rawWeights = (0..4).map { index ->
                        (interests.sumOf { it.rawImportance[index] } * 2 + interests.size) / (2 * interests.size)
                    }
                    val normalizedWeights = PersonalSightWeights.normalize(rawWeights)
                    PersonalFitGaugeCard(it, score, normalizedWeights)
                }
            }
            fit?.advisories?.forEach { ConditionLine(it) }
            ExperienceFitConstraintsSection(scoped, constraints) { updated ->
                if (exploreStore == null) localConstraints = updated
                else exploreStore.saveExperienceFitConstraints(updated)
            }
        }
    }
}

/** At larger font scales the two-column phone grid gracefully becomes one column. */
internal fun experienceInterestColumns(effectiveWidth: Float): Int = when {
    effectiveWidth >= 500f -> 3
    effectiveWidth >= 240f -> 2
    else -> 1
}

private fun interestIcon(preset: TravelerInterestPreset): ImageVector = when (preset) {
    TravelerInterestPreset.SPECTACLE_FIRST -> ExperienceGlyphs.Camera
    TravelerInterestPreset.RARE_AND_UNIQUE -> StatIcons.Diamond
    TravelerInterestPreset.DEEP_STORY -> StatIcons.Info
    TravelerInterestPreset.CALM_ATMOSPHERE -> StatIcons.Landscape
    TravelerInterestPreset.SMOOTH_LOGISTICS -> StatIcons.Timer
    TravelerInterestPreset.EASY_ACCESS -> StatIcons.Navigation
}

@Composable
private fun interestAccent(preset: TravelerInterestPreset): Color = when (preset) {
    TravelerInterestPreset.SPECTACLE_FIRST -> Color(0xFFE5B65F)
    TravelerInterestPreset.RARE_AND_UNIQUE -> Color(0xFFB29BE5)
    TravelerInterestPreset.DEEP_STORY -> Color(0xFF82AFDD)
    TravelerInterestPreset.CALM_ATMOSPHERE -> Color(0xFFDE91B6)
    TravelerInterestPreset.SMOOTH_LOGISTICS -> Color(0xFF75C9AF)
    TravelerInterestPreset.EASY_ACCESS -> MaterialTheme.colorScheme.primary
}

@Composable
private fun InterestFilterChip(
    label: String,
    chosen: Boolean,
    tag: String,
    icon: ImageVector,
    accent: Color,
    accessibilityLabel: String,
    modifier: Modifier = Modifier,
    onPick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val compactText = LocalDensity.current.fontScale <= 1.3f
    Surface(
        selected = chosen,
        onClick = onPick,
        modifier = modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag(tag)
            .semantics { contentDescription = accessibilityLabel },
        color = Color.Transparent,
        shape = RoundedCornerShape(10.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = if (chosen) accent.copy(alpha = 0.13f) else scheme.surfaceContainer.copy(alpha = 0.65f),
                border = BorderStroke(
                    if (chosen) 1.dp else 0.75.dp,
                    if (chosen) accent.copy(alpha = 0.58f) else scheme.outlineVariant.copy(alpha = 0.28f),
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 9.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        icon,
                        null,
                        Modifier.size(13.dp),
                        tint = if (chosen) accent else scheme.onSurfaceVariant.copy(alpha = 0.72f),
                    )
                    Text(
                        label,
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 11.sp,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (chosen) scheme.onSurface else scheme.onSurfaceVariant,
                        maxLines = if (compactText) 2 else Int.MAX_VALUE,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (chosen) {
                        Box(Modifier.size(5.dp).background(accent, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExperienceInterestGrid(
    interests: Set<TravelerInterestPreset>,
    onToggle: (TravelerInterestPreset) -> Unit,
) {
    val strings = LocalUiStrings.current
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-interest-grid")) {
        val columns = experienceInterestColumns(maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f))
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            TravelerInterestPreset.entries.chunked(columns).forEach { presets ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    presets.forEach { preset ->
                        InterestFilterChip(
                            label = strings.text(UiTextExperience.compactInterestKey(preset)),
                            chosen = preset in interests,
                            tag = "experience-interest-${preset.name.lowercase()}",
                            icon = interestIcon(preset),
                            accent = interestAccent(preset),
                            accessibilityLabel = strings.text(UiTextExperience.interestKey(preset)),
                            modifier = Modifier.weight(1f),
                        ) { onToggle(preset) }
                    }
                    repeat(columns - presets.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

internal fun toggleExperienceInterest(
    current: Set<TravelerInterestPreset>,
    preset: TravelerInterestPreset,
    focus: androidx.compose.ui.focus.FocusManager?,
    exploreStore: ExploreStateStore?,
): Set<TravelerInterestPreset> {
    if (preset in current) focus?.clearFocus(force = true)
    val updated = if (preset in current) current - preset else current + preset
    exploreStore?.saveExperienceInterests(updated)
    return updated
}

internal fun formatBudgetAmount(amount: Long, currency: String?): String = when (currency) {
    "USD" -> "$$amount"
    "EUR" -> "€$amount"
    "GBP" -> "£$amount"
    else -> amount.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExperienceFitConstraintsSection(
    guide: ExperienceGuideDto,
    constraints: ExperienceFitConstraints,
    onUpdate: (ExperienceFitConstraints) -> Unit,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val timeOptions = listOf(60, 120, 240, 480)
    val budgetOptions = listOf(0L, 15L, 30L, 60L)
    val activeCurrency = constraints.admissionCurrency
    val budget = constraints.admissionBudgetMajor?.takeIf { activeCurrency != null }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("experience-fit-constraints"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)),
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            VisitColumns(
                first = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(StatIcons.Timer, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            strings.text(UiTextExperience.AVAILABLE_TIME),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Segments(
                        options = timeOptions.map { it.toString() to strings.text(UiTextExperience.DURATION_HOURS, it / 60) },
                        selected = constraints.maxMinutes?.toString(),
                        prefix = "experience-fit-time",
                        minimum = 56,
                    ) { raw ->
                        val minutes = raw.toInt()
                        val selected = constraints.maxMinutes == minutes
                        if (selected) focus.clearFocus(force = true)
                        onUpdate(constraints.copy(maxMinutes = if (selected) null else minutes))
                    }
                    constraints.maxMinutes?.let { maxMinutes ->
                        ConstraintFitStatusLine(
                            label = strings.text(UiTextExperience.DURATION_HOURS, maxMinutes / 60),
                            fit = guide.durationFit(maxMinutes),
                            tag = "experience-fit-time-status",
                        )
                    }
                },
                second = {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            strings.text(UiTextExperience.ADMISSION_BUDGET),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (activeCurrency != null) {
                            Text(
                                activeCurrency,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    Segments(
                        options = budgetOptions.map { it.toString() to formatBudgetAmount(it, activeCurrency) },
                        selected = if (activeCurrency != null) budget?.toString() else null,
                        prefix = "experience-fit-budget",
                        minimum = 56,
                        enabled = activeCurrency != null,
                        accessibilityLabel = { id, label -> activeCurrency?.let { "$id $it" } ?: label },
                    ) { raw ->
                        val amount = raw.toLong()
                        val selected = activeCurrency != null && budget == amount
                        if (selected) {
                            focus.clearFocus(force = true)
                            onUpdate(constraints.copy(admissionBudgetMajor = null))
                        } else {
                            onUpdate(constraints.copy(admissionBudgetMajor = amount))
                        }
                    }
                    if (activeCurrency == null) {
                        val openSettings = LocalOpenPersonalFitSettings.current
                        Text(
                            strings.text(UiTextExperience.CURRENCY_IN_SETTINGS),
                            modifier = Modifier
                                .let {
                                    if (openSettings != null) it.clickable(role = Role.Button) {
                                        focus.clearFocus(force = true)
                                        openSettings()
                                    } else it
                                }
                                .testTag("experience-fit-currency-hint"),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (openSettings != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (budget != null) {
                        ConstraintFitStatusLine(
                            label = formatBudgetAmount(budget, activeCurrency),
                            fit = guide.admissionFit(budget, activeCurrency),
                            tag = "experience-fit-budget-status",
                        )
                    }
                },
            )
        }
    }
}

@Composable
private fun ConstraintFitStatusLine(
    label: String,
    fit: ConstraintFit,
    tag: String,
) {
    val strings = LocalUiStrings.current
    val accent = when (fit) {
        ConstraintFit.WITHIN -> TripventorySemanticColors.success
        ConstraintFit.MAY_EXCEED -> TripventorySemanticColors.warning
        ConstraintFit.EXCEEDS -> MaterialTheme.colorScheme.error
        ConstraintFit.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val statusIcon = when (fit) {
        ConstraintFit.WITHIN -> StatIcons.CheckCircle
        ConstraintFit.MAY_EXCEED -> StatIcons.Timer
        ConstraintFit.EXCEEDS -> StatIcons.Close
        ConstraintFit.UNKNOWN -> StatIcons.Info
    }
    Row(
        Modifier.fillMaxWidth().testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Surface(
            shape = RoundedCornerShape(50),
            color = accent.copy(alpha = 0.14f),
            border = BorderStroke(1.dp, accent.copy(alpha = 0.28f)),
        ) {
            Row(
                Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(statusIcon, null, Modifier.size(13.dp), tint = accent)
                Text(
                    strings.text(UiTextExperience.constraintKey(fit)),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = accent,
                )
            }
        }
    }
}
