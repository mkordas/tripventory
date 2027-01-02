package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceAlternativeDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceMeasurementDto
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.MonthRangeDto

private const val DEFAULT_VISIBLE_FACTORS = 4

/** Formats inclusive month ranges (including year-wrap such as `11..2`) using existing localized short month names. */
internal fun formatMonthRanges(ranges: List<MonthRangeDto>, strings: UiStrings): String =
    ranges.joinToString(", ") { range ->
        val start = strings.shortMonthName(range.startMonth)
        if (range.startMonth == range.endMonth) start else "$start–${strings.shortMonthName(range.endMonth)}"
    }

internal const val MINUTES_PER_DAY = 1440

/** Formats an on-site duration range in concise localized minutes, hours or days. */
internal fun formatDurationRange(duration: DurationRangeDto, strings: UiStrings): String {
    val min = duration.minMinutes
    val max = duration.maxMinutes
    val minHours = min % 60 == 0
    val maxHours = max % 60 == 0
    fun single(minutes: Int): String = when {
        minutes == MINUTES_PER_DAY -> strings.text(UiTextExperience.DURATION_DAY)
        minutes > MINUTES_PER_DAY && minutes % MINUTES_PER_DAY == 0 ->
            strings.text(UiTextExperience.DURATION_DAYS, minutes / MINUTES_PER_DAY)
        minutes % 60 == 0 -> strings.text(UiTextExperience.DURATION_HOURS, minutes / 60)
        else -> strings.text(UiTextExperience.DURATION_MINUTES, minutes)
    }
    if (max >= MINUTES_PER_DAY) return when {
        min == max -> single(max)
        min % MINUTES_PER_DAY == 0 && max % MINUTES_PER_DAY == 0 ->
            strings.text(UiTextExperience.DURATION_DAYS_RANGE, min / MINUTES_PER_DAY, max / MINUTES_PER_DAY)
        else -> strings.text(UiTextExperience.DURATION_MIXED_RANGE, single(min), single(max))
    }
    return when {
        min == max && minHours -> strings.text(UiTextExperience.DURATION_HOURS, min / 60)
        min == max -> strings.text(UiTextExperience.DURATION_MINUTES, min)
        minHours && maxHours -> strings.text(UiTextExperience.DURATION_HOURS_RANGE, min / 60, max / 60)
        else -> strings.text(UiTextExperience.DURATION_MINUTES_RANGE, min, max)
    }
}

/** Returns fresh factors sorted by severity/polarity, capped to [DEFAULT_VISIBLE_FACTORS] unless [expanded]. */
internal fun visibleExperienceFactors(guide: ExperienceGuideDto, expanded: Boolean): List<ExperienceFactorDto> {
    val sorted = guide.freshFactors()
    return if (expanded || sorted.size <= DEFAULT_VISIBLE_FACTORS) sorted else sorted.take(DEFAULT_VISIBLE_FACTORS)
}
internal fun polarityMarker(polarity: FactorPolarity) = when (polarity) {
    FactorPolarity.ENHANCES -> StatIcons.CheckCircle
    FactorPolarity.CONDITION -> StatIcons.Info
    FactorPolarity.DIMINISHES -> StatIcons.Shield
}

@Composable
internal fun VisitColumns(first: @Composable () -> Unit, second: @Composable () -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (effectiveWidth >= 504f) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { first() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { second() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                first()
                second()
            }
        }
    }
}

@Composable
internal fun polarityAccent(polarity: FactorPolarity, severity: FactorSeverity, fallback: Color): Color = when (polarity) {
    FactorPolarity.ENHANCES -> TripventorySemanticColors.success
    FactorPolarity.CONDITION -> fallback
    FactorPolarity.DIMINISHES -> if (severity == FactorSeverity.CRITICAL) TripventorySemanticColors.warning else TripventorySemanticColors.warning.copy(alpha = 0.88f)
}

internal fun formatExperienceMeasurement(measure: ExperienceMeasurementDto, strings: UiStrings): String {
    val unit = measure.unit
    fun format(value: Long): String = when (unit) {
        ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY -> formatLocalMinutes(value)
        ExperienceMeasureUnit.CURRENCY_MINOR -> {
            val scale = measure.currencyScale ?: 0
            val divisor = (1..scale).fold(1.0) { total, _ -> total * 10 }
            if (measure.currency == "USD") formatUsdAmount(value / divisor, strings)
            else "${strings.decimal(value / divisor, scale)} ${measure.currency.orEmpty()}"
        }
        else -> strings.integer(value)
    }
    val value = if (measure.minimum == measure.maximum) format(measure.minimum)
    else "${format(measure.minimum)}–${format(measure.maximum)}"
    return if (unit in setOf(ExperienceMeasureUnit.CURRENCY_MINOR, ExperienceMeasureUnit.COUNT)) value
    else "$value ${strings.text(UiTextExperience.measureKey(unit))}"
}

/** A factual policy or facility has a state, not a severity. Editorial impact still ranks conditions internally. */
private val factualExperienceCodes = setOf(
    ExperienceFactorCode.ADVANCE_BOOKING_REQUIRED,
    ExperienceFactorCode.TIMED_ENTRY_REQUIRED,
    ExperienceFactorCode.PERMIT_REQUIRED,
    ExperienceFactorCode.TICKET_LOTTERY,
    ExperienceFactorCode.FREE_ENTRY,
    ExperienceFactorCode.PAID_EXTRAS,
    ExperienceFactorCode.DYNAMIC_PRICING,
    ExperienceFactorCode.TOURIST_PRICING,
    ExperienceFactorCode.WEEKLY_CLOSURE,
    ExperienceFactorCode.FRIDAY_CLOSURE,
    ExperienceFactorCode.SEASONAL_CLOSURE,
    ExperienceFactorCode.GUIDE_REQUIRED,
    ExperienceFactorCode.GUIDE_OPTIONAL,
    ExperienceFactorCode.AUDIOGUIDE_INCLUDED,
    ExperienceFactorCode.GROUP_ONLY,
    ExperienceFactorCode.FIXED_ROUTE,
    ExperienceFactorCode.NO_FREE_ROAM,
    ExperienceFactorCode.FREE_ROAM,
    ExperienceFactorCode.PARTIAL_ACCESS,
    ExperienceFactorCode.FULL_ACCESS,
    ExperienceFactorCode.EXTERIOR_ONLY,
    ExperienceFactorCode.CORE_ACCESS_RESTRICTED,
    ExperienceFactorCode.ACCESS_ELIGIBILITY_RESTRICTED,
    ExperienceFactorCode.PHOTO_ALLOWED,
    ExperienceFactorCode.PHOTO_PROHIBITED,
    ExperienceFactorCode.PHOTO_PROHIBITED_CORE,
    ExperienceFactorCode.PHOTO_RESTRICTED,
    ExperienceFactorCode.VIDEO_ALLOWED,
    ExperienceFactorCode.VIDEO_PROHIBITED,
    ExperienceFactorCode.DRONE_PROHIBITED,
    ExperienceFactorCode.TRIPOD_PROHIBITED,
    ExperienceFactorCode.FLASH_PROHIBITED,
    ExperienceFactorCode.PRO_EQUIPMENT_RESTRICTED,
    ExperienceFactorCode.DRESS_CODE,
    ExperienceFactorCode.ID_REQUIRED,
    ExperienceFactorCode.AGE_RESTRICTION,
    ExperienceFactorCode.HEALTH_RESTRICTION,
    ExperienceFactorCode.STEP_FREE_ACCESS,
    ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS,
    ExperienceFactorCode.WHEELCHAIR_MOBILITY,
    ExperienceFactorCode.TOILET_ACCESS,
    ExperienceFactorCode.FOUR_WHEEL_DRIVE_REQUIRED,
    ExperienceFactorCode.NO_PUBLIC_TRANSPORT,
    ExperienceFactorCode.RAIL_ACCESS,
    ExperienceFactorCode.FREE_SHUTTLE,
    ExperienceFactorCode.CAR_FREE_ZONE,
    ExperienceFactorCode.NO_SHADE,
    ExperienceFactorCode.NO_DRINKING_WATER,
)

internal data class ExperienceFactorReadout(val title: String, val value: String, val showImpact: Boolean)

/** Never infer full/partial accessibility, or yes/no, from editorial severity. */
internal fun experienceFactorReadout(factor: ExperienceFactorDto, strings: UiStrings): ExperienceFactorReadout {
    val factual = factor.code in factualExperienceCodes
    val partial = factor.code == ExperienceFactorCode.PARTIAL_STEP_FREE_ACCESS &&
        factor.factState == FactorFactState.PRESENT
    val titleCode = if (partial) ExperienceFactorCode.STEP_FREE_ACCESS else factor.code
    val title = strings.text(UiTextExperience.factorKey(titleCode))
    val measurement = factor.measurement
    val value = when {
        factor.factState == FactorFactState.NOT_APPLICABLE -> strings.text(UiTextExperience.FACT_NOT_APPLICABLE)
        factor.factState == FactorFactState.ABSENT ->
            strings.text(if (factual) UiTextExperience.FACT_NO else UiTextExperience.FACT_ABSENT)
        measurement != null -> formatExperienceMeasurement(measurement, strings)
        partial -> strings.text(UiTextExperience.FACT_PARTIAL)
        factual -> strings.text(
            if (factor.factState == FactorFactState.PRESENT) UiTextExperience.FACT_YES else UiTextExperience.FACT_UNKNOWN,
        )
        else -> return ExperienceFactorReadout(title, strings.text(UiTextExperience.severityKey(factor.severity)), true)
    }
    return ExperienceFactorReadout(title, value, false)
}

internal fun freshExperienceAlternatives(guide: ExperienceGuideDto): List<ExperienceAlternativeDto> =
    guide.alternatives.filter { !it.stale && alternativeChipTitle(it) != null }

internal fun alternativeChipTitle(alternative: ExperienceAlternativeDto): String? =
    alternative.targetName?.trim()?.takeIf { it.isNotEmpty() }

internal fun experienceVariantTitle(variant: ExperienceVariantDto, strings: UiStrings): String =
    strings.text(variant.label?.let(UiTextExperience::variantLabelKey) ?: UiTextExperience.variantKey(variant.kind))

/** Progressive-disclosure *Plan your visit* card rendered on canonical attraction detail pages. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceExperienceCard(
    guide: ExperienceGuideDto,
    modifier: Modifier = Modifier,
    score: io.tripventory.shared.api.SightScore? = null,
    currentMonth: Int = 1,
    exploreStore: ExploreStateStore? = null,
    onOpenEntity: ((String) -> Unit)? = null,
) {
    // An unresolved name (for example an older cached API response) is not
    // displayable content. Never expose a canonical UUID as the place title.
    val freshAlternatives = remember(guide.alternatives) { freshExperienceAlternatives(guide) }
    if (!guide.copy(alternatives = freshAlternatives).hasFreshContent) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showAllFactors by remember(guide.attractionId) { mutableStateOf(false) }
    var showSources by remember(guide.attractionId) { mutableStateOf(false) }
    var showNotes by remember(guide.attractionId) { mutableStateOf(false) }

    val freshProfile = !guide.stale
    var optimizing by remember(guide.attractionId) { mutableStateOf(false) }
    val resolvedPrice = remember(guide, strings.language.code) { resolveAdmissionPriceTier(guide, strings) }
    val allFactors = guide.freshFactors()
    val shownFactors = visibleExperienceFactors(guide, showAllFactors)
    val sources = remember(guide) {
        buildList {
            if (freshProfile) addAll(guide.sourceUrls)
            allFactors.forEach { addAll(it.sourceUrls) }
            guide.variants.forEach { variant -> addAll(variant.sourceUrls); variant.factors.forEach { addAll(it.sourceUrls) } }
            freshAlternatives.forEach { addAll(it.sourceUrls) }
        }.distinct()
    }
    val oldestVerified = remember(guide) {
        buildList {
            if (freshProfile) guide.verifiedOn?.let { add(it) }
            allFactors.forEach { add(it.verifiedOn) }
            guide.variants.forEach { variant -> add(variant.verifiedOn); variant.factors.forEach { add(it.verifiedOn) } }
            freshAlternatives.forEach { add(it.verifiedOn) }
        }.minOrNull()
    }

    Surface(modifier.fillMaxWidth().testTag("place-experience-card"), shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(strings.text(UiTextExperience.TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if (freshProfile) guide.detourWorthiness?.let { detour ->
                    val (bg, fg) = when (detour) {
                        DetourWorthiness.WORLD_JOURNEY -> TripventorySemanticColors.achievementContainer to TripventorySemanticColors.onAchievementContainer
                        DetourWorthiness.MAJOR_DETOUR -> TripventorySemanticColors.successContainer to TripventorySemanticColors.onSuccessContainer
                        else -> MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer
                    }
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = bg,
                        modifier = Modifier.testTag("place-experience-detour"),
                    ) {
                        Text(
                            strings.text(UiTextExperience.detourKey(detour)),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = fg,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            guide.estimatedProfile?.let { estimate ->
                Column(Modifier.fillMaxWidth().testTag("experience-editorial-estimate"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(strings.text("experience.editorial_estimate"), style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    estimate.duration?.let { DurationTelemetryTile(it, tag = "place-experience-estimate-timing") }
                    if (estimate.bestMonths.isNotEmpty()) Text(strings.text(UiTextExperience.BEST_MONTHS) + ": " + formatMonthRanges(estimate.bestMonths, strings))
                    if (estimate.avoidMonths.isNotEmpty()) Text(strings.text(UiTextExperience.AVOID_MONTHS) + ": " + formatMonthRanges(estimate.avoidMonths, strings))
                    estimate.bestTimeOfDay?.let { Text(strings.text(UiTextExperience.BEST_TIME) + ": " + strings.text(UiTextExperience.timeOfDayKey(it))) }
                    estimate.reliability?.let { Text(strings.text(UiTextExperience.RELIABILITY_LABEL) + ": " + strings.text(UiTextExperience.reliabilityKey(it))) }
                    estimate.detourWorthiness?.let { Text(strings.text(UiTextExperience.detourKey(it))) }
                }
            }
            val hasSeason = freshProfile && !optimizing && (guide.bestMonths.isNotEmpty() || guide.avoidMonths.isNotEmpty())
            val hasSummary = freshProfile && (guide.bestTimeOfDay != null || guide.effectiveDuration != null || guide.reliability != null)
            if (hasSeason || hasSummary || resolvedPrice != null) {
                BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-guide-overview")) {
                    val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                    val season: @Composable () -> Unit = {
                        if (hasSeason) ExperienceSeasonChart(guide, currentMonth = currentMonth)
                    }
                    val summary: @Composable () -> Unit = {
                        if (hasSummary) {
                            guide.bestTimeOfDay?.let { ExperienceDaypartChart(it) }
                            ExperienceTelemetryRow(guide)
                        }
                    }
                    val price: @Composable () -> Unit = { resolvedPrice?.let { PriceTierTelemetryTile(it) } }
                    val daypart = guide.bestTimeOfDay
                    if (effectiveWidth >= 680f && hasSeason && hasSummary) {
                        if (resolvedPrice != null || daypart == null) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.Top) {
                                Column(Modifier.weight(1.15f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    season()
                                    price()
                                }
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) { summary() }
                            }
                        } else {
                            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.Top) {
                                    Box(Modifier.weight(1.15f)) { season() }
                                    Box(Modifier.weight(1f)) { ExperienceDaypartChart(daypart) }
                                }
                                ExperienceTelemetryRow(guide)
                            }
                        }
                    } else {
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            season()
                            summary()
                            price()
                        }
                    }
                }
            }
            if (freshProfile) ExperienceHourWindowChart(allFactors)
            if (allFactors.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        strings.text(UiTextExperience.KEY_FACTORS),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                        Text(
                            strings.integer(allFactors.size.toLong()),
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
                ExperienceFactorGrid(shownFactors, strings)
                if (allFactors.size > DEFAULT_VISIBLE_FACTORS) {
                    val hiddenCount = allFactors.size - DEFAULT_VISIBLE_FACTORS
                    TextButton(
                        onClick = {
                            if (showAllFactors) focus.clearFocus(force = true)
                            showAllFactors = !showAllFactors
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("place-experience-factors-toggle"),
                    ) {
                        Text(
                            if (showAllFactors) {
                                strings.text(UiTextExperience.SHOW_FEWER_FACTORS)
                            } else {
                                strings.text(UiTextExperience.SHOW_ALL_FACTORS, hiddenCount)
                            },
                        )
                    }
                }
            }

            if (freshAlternatives.isNotEmpty()) {
                SmartAlternativesSection(
                    alternatives = freshAlternatives,
                    strings = strings,
                    onOpenEntity = if (onOpenEntity != null) { targetId ->
                        focus.clearFocus(force = true)
                        onOpenEntity(targetId)
                    } else null,
                )
            }

            Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column {
                    if (guide.variants.isNotEmpty()) {
                        var showVariants by remember(guide.attractionId) { mutableStateOf(false) }
                        ExperienceDisclosure(strings.text(UiTextExperience.VARIANTS), StatIcons.Explore, showVariants, "experience-variants-toggle", guide.variants.size.toString()) {
                            if (showVariants) focus.clearFocus(force = true)
                            showVariants = !showVariants
                        }
                        if (showVariants) BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-variant-options")) {
                            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                            val columns = if (effectiveWidth >= 540f) 2 else 1
                            Column(
                                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                guide.variants.chunked(columns).forEach { group ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        group.forEach { variant ->
                                            Surface(
                                                Modifier.weight(1f).testTag("experience-option-${variant.variantId}"),
                                                shape = RoundedCornerShape(14.dp),
                                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                            ) {
                                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Text(experienceVariantTitle(variant, strings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                                                    variant.signatureExperience?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                                                    val prefix = "experience-option-${variant.variantId}"
                                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        if (variant.bestMonths.isNotEmpty()) ExperienceMetaChip(
                                                            strings.text(UiTextExperience.BEST_MONTHS), formatMonthRanges(variant.bestMonths, strings),
                                                            MaterialTheme.colorScheme.primary, "$prefix-best")
                                                        if (variant.avoidMonths.isNotEmpty()) ExperienceMetaChip(
                                                            strings.text(UiTextExperience.AVOID_MONTHS), formatMonthRanges(variant.avoidMonths, strings),
                                                            TripventorySemanticColors.warning, "$prefix-avoid")
                                                        variant.bestTimeOfDay?.let {
                                                            ExperienceMetaChip(strings.text(UiTextExperience.DAYPART_CHART), strings.text(UiTextExperience.timeOfDayKey(it)),
                                                                MaterialTheme.colorScheme.primary, "$prefix-daypart")
                                                        }
                                                        variant.effectiveDuration?.let {
                                                            ExperienceMetaChip(strings.text(UiTextExperience.DURATION), formatDurationRange(it, strings),
                                                                MaterialTheme.colorScheme.primary, "$prefix-duration")
                                                        }
                                                    }
                                                    variant.proTip?.let {
                                                        ExperienceCalloutRow(StatIcons.Info, strings.text(UiTextExperience.PRO_TIP), it, TripventorySemanticColors.achievement, "$prefix-tip")
                                                    }
                                                    variant.bestViewpoint?.let {
                                                        ExperienceCalloutRow(StatIcons.Place, strings.text(UiTextExperience.BEST_VIEWPOINT), it, MaterialTheme.colorScheme.primary, "$prefix-view")
                                                    }
                                                    ExperienceFactorGrid(variant.factors, strings)
                                                    variant.factors.forEach { factor ->
                                                        factor.detail?.takeIf { it.isNotBlank() }?.let {
                                                            ExperienceCalloutRow(ExperienceGlyphs.factor(factor.code), strings.text(UiTextExperience.factorKey(factor.code)), it,
                                                                MaterialTheme.colorScheme.onSurfaceVariant, "$prefix-${factor.code.name}")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        repeat(columns - group.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                                    }
                                }
                            }
                        }
                    }

                    if (guide.hasVerifiedContent) ExperiencePlanningTools(guide, score, currentMonth, exploreStore, optimizing) { optimizing = !optimizing }

                    if ((freshProfile && listOf(guide.signatureExperience, guide.proTip, guide.bestViewpoint).any { !it.isNullOrBlank() }) || allFactors.any { !it.detail.isNullOrBlank() }) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ExperienceDisclosure(strings.text(UiTextExperience.LOCAL_NOTES), StatIcons.Info, showNotes, "place-experience-notes-toggle") {
                            if (showNotes) focus.clearFocus(force = true)
                            showNotes = !showNotes
                        }
                        if (showNotes) Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            VisitColumns(
                                first = {
                                    guide.signatureExperience?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                                        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("place-experience-signature"))
                                    }
                                    guide.bestViewpoint?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                                        ExperienceCalloutRow(StatIcons.Place, strings.text(UiTextExperience.BEST_VIEWPOINT), it, MaterialTheme.colorScheme.primary, "place-experience-viewpoint")
                                    }
                                    guide.proTip?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                                        ExperienceCalloutRow(StatIcons.Info, strings.text(UiTextExperience.PRO_TIP), it, TripventorySemanticColors.achievement, "place-experience-pro-tip")
                                    }
                                },
                                second = {
                                    allFactors.forEach { factor ->
                                        factor.detail?.takeIf { it.isNotBlank() }?.let {
                                            ExperienceCalloutRow(ExperienceGlyphs.factor(factor.code), strings.text(UiTextExperience.factorKey(factor.code)), it, MaterialTheme.colorScheme.onSurfaceVariant, "experience-factor-note-${factor.code.name.lowercase()}")
                                        }
                                    }
                                },
                            )
                        }
                    }

                    if (sources.isNotEmpty()) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        ExperienceDisclosure(
                            strings.text(if (showSources) UiTextExperience.SOURCES_HIDE else UiTextExperience.SOURCES_SHOW),
                            StatIcons.Public, showSources, "place-experience-sources-toggle", sources.size.toString(),
                        ) {
                            if (showSources) focus.clearFocus(force = true)
                            showSources = !showSources
                        }
                        if (showSources) {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).testTag("place-experience-sources"),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                oldestVerified?.let { date ->
                                    Text(
                                        strings.text(UiTextExperience.OLDEST_VERIFIED_ON, date),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
                                sources.forEach { url ->
                                    TextButton(onClick = { focus.clearFocus(force = true); runCatching { uriHandler.openUri(url) } }, modifier = Modifier.heightIn(min = 48.dp)) {
                                        Text(sourceDisplayLabel(url), style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { contentDescription = url })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SmartAlternativesSection(
    alternatives: List<ExperienceAlternativeDto>,
    strings: UiStrings,
    onOpenEntity: ((String) -> Unit)?,
) {
    Column(
        Modifier.fillMaxWidth().testTag("place-experience-alternatives"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                strings.text(UiTextExperience.SMART_ALTERNATIVES),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Text(
                    strings.integer(alternatives.size.toLong()),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
            val columns = if (effectiveWidth >= 600f && alternatives.size > 1) 2 else 1
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                alternatives.chunked(columns).forEach { line ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        line.forEach card@{ alternative ->
                            val title = alternativeChipTitle(alternative) ?: return@card
                            val reasonLabel = strings.text(UiTextExperience.alternativeReasonKey(alternative.reason))
                            val note = alternative.note?.trim()?.takeIf { it.isNotEmpty() }
                            val a11yLabel = listOfNotNull(title, reasonLabel, note).joinToString(" · ")
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.weight(1f)
                                    .heightIn(min = 64.dp)
                                    .testTag("place-experience-alternative-${alternative.targetAttractionId}")
                                    .let { m ->
                                        if (onOpenEntity != null) {
                                            m.clickable(role = Role.Button, onClick = { onOpenEntity(alternative.targetAttractionId) })
                                        } else m
                                    }
                                    .semantics { contentDescription = a11yLabel },
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Icon(
                                        StatIcons.Landscape,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(4.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                title,
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurface,
                                            )
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.14f),
                                            ) {
                                                Text(
                                                    reasonLabel,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                        if (note != null) {
                                            Text(
                                                note,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    if (onOpenEntity != null) {
                                        Icon(
                                            ExperienceGlyphs.ChevronRight,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                        }
                        repeat(columns - line.size) { androidx.compose.foundation.layout.Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

/** Restore the compact A bento: responsive, source-backed duration and qualitative reliability. */
@Composable
private fun ExperienceTelemetryRow(guide: ExperienceGuideDto) {
    val duration = guide.effectiveDuration
    val reliability = guide.reliability
    if (duration == null && reliability == null) return
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (duration != null && reliability != null && effectiveWidth >= 280f) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DurationTelemetryTile(duration, Modifier.weight(1.1f).heightIn(min = 104.dp))
                ReliabilityTelemetryTile(reliability, Modifier.weight(1f).heightIn(min = 104.dp))
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                duration?.let { DurationTelemetryTile(it) }
                reliability?.let { ReliabilityTelemetryTile(it) }
            }
        }
    }
}

@Composable
private fun ExperienceMetaChip(
    label: String,
    value: String,
    accent: Color,
    tag: String,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.testTag(tag),
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = accent)
        }
    }
}

@Composable
private fun ExperienceCalloutRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    body: String,
    tint: Color,
    tag: String,
) {
    Row(
        Modifier.fillMaxWidth().testTag(tag),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(18.dp), tint = tint)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = tint, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

internal fun urlHostLabel(url: String): String =
    url.trim()
        .substringAfter("://", missingDelimiterValue = url.trim())
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .removePrefix("www.")
        .ifBlank { url.trim() }

internal fun sourceDisplayLabel(url: String): String {
    val host = urlHostLabel(url)
    val segment = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        .replace('-', ' ').replace('_', ' ').take(70)
    return if (segment == host || segment.isBlank() || segment.all { it.isDigit() }) host else "$host · $segment"
}

@Composable
private fun ExperienceFactorGrid(factors: List<ExperienceFactorDto>, strings: UiStrings) {
    if (factors.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-factor-grid")) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            factors.size == 1 -> 1
            effectiveWidth >= 740f && factors.size == 3 -> 3
            effectiveWidth >= 490f -> 2
            else -> 1
        }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            factors.chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    line.forEach { factor ->
                        Surface(
                            Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            androidx.compose.foundation.layout.Box(Modifier.padding(10.dp)) { ExperienceFactorRow(factor, strings) }
                        }
                    }
                    if (line.size < columns) androidx.compose.foundation.layout.Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ExperienceFactorRow(factor: ExperienceFactorDto, strings: UiStrings) {
    val readout = experienceFactorReadout(factor, strings)
    val inactive = factor.factState == FactorFactState.ABSENT || factor.factState == FactorFactState.NOT_APPLICABLE ||
        (!readout.showImpact && factor.factState == null && factor.measurement == null)
    val accent = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else
        polarityAccent(factor.polarity, factor.severity, MaterialTheme.colorScheme.onSurfaceVariant)
    val a11ySummary = if (readout.showImpact) {
        "${strings.text(UiTextExperience.polarityKey(factor.polarity))}: ${readout.title} (${readout.value})"
    } else "${readout.title}: ${readout.value}"

    Row(
        Modifier.fillMaxWidth().semantics { contentDescription = a11ySummary }
            .testTag("place-experience-factor-${factor.code.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).background(accent.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(ExperienceGlyphs.factor(factor.code), null, Modifier.size(17.dp), tint = accent)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(readout.title, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (readout.showImpact) {
                    Icon(polarityMarker(factor.polarity), null, Modifier.size(13.dp), tint = accent)
                    Canvas(Modifier.size(22.dp, 13.dp)) {
                        val cell = size.width / 4
                        repeat(4) { i ->
                            val x = cell * (i + 0.5f)
                            drawLine(if (i <= factor.severity.ordinal) accent else accent.copy(alpha = 0.22f),
                                Offset(x, size.height), Offset(x, size.height * (3 - i) / 4), cell * 0.58f)
                        }
                    }
                }
                Text(readout.value, style = MaterialTheme.typography.labelMedium, color = accent)
            }
        }
    }
}
