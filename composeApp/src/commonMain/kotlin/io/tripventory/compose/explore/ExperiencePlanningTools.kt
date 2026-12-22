package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.experience.ExperienceFitEvaluator
import io.tripventory.shared.experience.TravelerInterestPreset
import io.tripventory.shared.experience.evaluateCombined
import io.tripventory.shared.experience.optimizeVisit
import io.tripventory.shared.experience.durationFit
import io.tripventory.shared.experience.admissionFit
import io.tripventory.shared.api.ExperienceFactorCode

@Composable
internal fun ChoicePill(
    label: String, chosen: Boolean, tag: String, modifier: Modifier = Modifier,
    segmented: Boolean = false, onPick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        selected = chosen, onClick = onPick,
        modifier = modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).testTag(tag),
        color = Color.Transparent, shape = RoundedCornerShape(50),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Surface(
                shape = RoundedCornerShape(50),
                color = if (chosen) scheme.primary.copy(alpha = 0.22f) else Color.Transparent,
                border = if (segmented && !chosen) null else androidx.compose.foundation.BorderStroke(
                    1.dp, if (chosen) scheme.primary else scheme.outlineVariant),
                modifier = if (segmented) Modifier.fillMaxWidth() else Modifier,
            ) {
                Row(Modifier.padding(horizontal = if (segmented) 4.dp else 10.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    if (chosen && !segmented) {
                        Icon(StatIcons.Check, null, Modifier.size(14.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(label, style = MaterialTheme.typography.labelMedium,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        fontWeight = if (chosen) FontWeight.Bold else FontWeight.Medium,
                        color = if (chosen) scheme.onSurface else scheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun Segments(
    options: List<Pair<String, String>>, selected: String?, prefix: String,
    minimum: Int = 64, choose: (String) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val capacity = (effectiveWidth / minimum).toInt().coerceIn(1, options.size)
        val columns = if (capacity == 2 && options.size == 3) 1 else capacity
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.chunked(columns).forEach { line ->
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                        line.forEach { (id, label) ->
                            ChoicePill(label, selected == id, "$prefix-$id", Modifier.weight(1f), segmented = true) { choose(id) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConditionLine(code: ExperienceFactorCode) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(ExperienceGlyphs.factor(code), null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(LocalUiStrings.current.text(UiTextExperience.factorKey(code)), style = MaterialTheme.typography.bodyMedium)
    }
}

/** On-demand planning; no live weather or booking availability is implied. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperiencePlanningTools(guide: ExperienceGuideDto, score: SightScore?, currentMonth: Int, exploreStore: ExploreStateStore?,
    optimizing: Boolean, onToggleOptimizer: () -> Unit,
) {
    val strings = LocalUiStrings.current
    var selectedMonth by remember(guide.attractionId, currentMonth) { mutableStateOf(currentMonth) }
    var selectedVariant by remember(guide.attractionId) { mutableStateOf<String?>(null) }
    var fitting by remember(guide.attractionId) { mutableStateOf(false) }
    var interests by remember(guide.attractionId, exploreStore) { mutableStateOf(exploreStore?.experienceInterests().orEmpty()) }
    var timeBudget by remember(guide.attractionId) { mutableStateOf<Int?>(null) }
    var priceBudget by remember(guide.attractionId) { mutableStateOf<Long?>(null) }

    val variant = guide.variants.find { it.variantId == selectedVariant }
    val scoped = if (variant == null) guide else guide.copy(
        bestMonths = variant.bestMonths, avoidMonths = variant.avoidMonths,
        bestTimeOfDay = variant.bestTimeOfDay, typicalDuration = variant.typicalDuration,
        reliability = variant.reliability, signatureExperience = variant.signatureExperience,
        proTip = variant.proTip, bestViewpoint = variant.bestViewpoint,
        stale = false, factors = variant.factors, variants = emptyList(),
    )

    val currency = scoped.freshFactors().firstOrNull { it.code == ExperienceFactorCode.ADMISSION_PRICE }
        ?.measurement?.currency ?: "EUR"
    val variantBar: @Composable () -> Unit = {
        if (guide.variants.isNotEmpty()) {
            Segments(listOf("default" to strings.text(UiTextExperience.TITLE)) +
                guide.variants.map { it.variantId to strings.text(UiTextExperience.variantKey(it.kind)) },
                variant?.variantId ?: "default", "experience-variant", minimum = 94) { id ->
                selectedVariant = id.takeUnless { it == "default" }
                priceBudget = null
            }
        }
    }
    if (guide.variants.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ExperienceDisclosure(strings.text(UiTextExperience.OPTIMIZER), StatIcons.CalendarMonth, optimizing,
        "experience-optimizer-toggle", strings.shortMonthName(selectedMonth)) { onToggleOptimizer() }
    if (optimizing) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            variantBar()
            val plan = scoped.optimizeVisit(selectedMonth)
            ExperienceSeasonChart(scoped, selectedMonth) { selectedMonth = it }
            VisitColumns(
                first = {
                    Text(strings.text(UiTextExperience.timingKey(plan.timing)), style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.primary)
                    plan.keyConditions.forEach { ConditionLine(it.code) }
                },
                second = {
                    if (!scoped.stale) scoped.bestTimeOfDay?.let { ExperienceDaypartChart(it) }
                    variant?.proTip?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                },
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    ExperienceDisclosure(strings.text(UiTextExperience.PERSONAL_FIT), StatIcons.Favorite, fitting,
        "experience-fit-toggle", interests.size.takeIf { it > 0 }?.toString()) { fitting = !fitting }
    if (fitting) {
        Column(Modifier.fillMaxWidth().padding(12.dp).testTag("experience-fit-content"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!optimizing) variantBar()
            else variant?.let { Text(strings.text(UiTextExperience.variantKey(it.kind)), style = MaterialTheme.typography.titleSmall) }
            if (interests.isEmpty()) Text(strings.text(UiTextExperience.PERSONAL_FIT_EMPTY), style = MaterialTheme.typography.bodySmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TravelerInterestPreset.entries.forEach { preset ->
                    ChoicePill(strings.text(UiTextExperience.interestKey(preset)), preset in interests,
                        "experience-interest-${preset.name.lowercase()}") {
                        interests = if (preset in interests) interests - preset else interests + preset
                        exploreStore?.saveExperienceInterests(interests)
                    }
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
                fit.advisories.forEach { ConditionLine(it.code) }
            }
            val time: @Composable () -> Unit = {
                Text(strings.text(UiTextExperience.AVAILABLE_TIME), style = MaterialTheme.typography.labelLarge)
                Segments(listOf(60, 120, 240).map { it.toString() to strings.text(UiTextExperience.DURATION_HOURS, it / 60) },
                    timeBudget?.toString(), "experience-time-budget") { id ->
                    timeBudget = id.toInt().takeUnless { it == timeBudget }
                }
                timeBudget?.let { available ->
                    Text(strings.text(UiTextExperience.constraintKey(scoped.durationFit(available))), modifier = Modifier.testTag("experience-time-fit-result"), style = MaterialTheme.typography.bodySmall)
                }
            }
            val admission: @Composable () -> Unit = {
                Text(strings.text(UiTextExperience.ADMISSION_BUDGET) + " · " + currency,
                    Modifier.testTag("experience-admission-budget"), style = MaterialTheme.typography.labelLarge)
                Segments(listOf(0, 10, 20, 50).map { it.toString() to strings.integer(it.toLong()) },
                    priceBudget?.toString(), "experience-price-budget", minimum = 52) { id ->
                    priceBudget = id.toLong().takeUnless { it == priceBudget }
                }
                priceBudget?.let { budget ->
                    Text(strings.text(UiTextExperience.constraintKey(scoped.admissionFit(budget, currency))),
                        Modifier.testTag("experience-price-fit-result"), style = MaterialTheme.typography.bodySmall)
                }
            }
            VisitColumns(time, admission)
        }
    }
}
