package io.tripventory.compose.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceMeasurementDto
import io.tripventory.shared.api.ExperienceVariantDto
import io.tripventory.shared.api.FactorFactState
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

/** Formats an on-site duration range in concise localized minutes or hours. */
internal fun formatDurationRange(duration: DurationRangeDto, strings: UiStrings): String {
    val min = duration.minMinutes
    val max = duration.maxMinutes
    val minHours = min % 60 == 0
    val maxHours = max % 60 == 0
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

/** Distinct non-color text marker paired with semantic colors so polarity never relies on hue alone. */
internal fun polarityMarker(polarity: FactorPolarity): String = when (polarity) {
    FactorPolarity.ENHANCES -> "+"
    FactorPolarity.CONDITION -> "•"
    FactorPolarity.DIMINISHES -> "!"
}

private fun polarityAccent(polarity: FactorPolarity, severity: FactorSeverity, fallback: Color): Color = when (polarity) {
    FactorPolarity.ENHANCES -> TripventorySemanticColors.success
    FactorPolarity.CONDITION -> fallback
    FactorPolarity.DIMINISHES -> if (severity == FactorSeverity.CRITICAL) TripventorySemanticColors.warning else TripventorySemanticColors.warning.copy(alpha = 0.9f)
}

private fun detourContainer(level: DetourWorthiness): Pair<Color, Color> = when (level) {
    DetourWorthiness.WORLD_JOURNEY -> TripventorySemanticColors.achievementContainer to TripventorySemanticColors.onAchievementContainer
    DetourWorthiness.MAJOR_DETOUR -> TripventorySemanticColors.successContainer to TripventorySemanticColors.onSuccessContainer
    DetourWorthiness.WORTH_A_STOP,
    DetourWorthiness.IF_PASSING_BY,
    DetourWorthiness.SKIP_OR_NICHE,
    -> TripventorySemanticColors.successContainer.copy(alpha = 0.45f) to Color.Unspecified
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

/** Progressive-disclosure *Plan your visit* bento dashboard rendered on canonical attraction detail pages. */
@Composable
internal fun PlaceExperienceCard(
    guide: ExperienceGuideDto,
    modifier: Modifier = Modifier,
    score: io.tripventory.shared.api.SightScore? = null,
    currentMonth: Int = 1,
    exploreStore: ExploreStateStore? = null,
) {
    if (!guide.hasFreshContent) return
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showAllFactors by remember(guide.attractionId) { mutableStateOf(false) }
    var showVariants by remember(guide.attractionId) { mutableStateOf(false) }
    var showSources by remember(guide.attractionId) { mutableStateOf(false) }
    var showNotes by remember(guide.attractionId) { mutableStateOf(false) }

    val freshProfile = !guide.stale
    val allFactors = guide.freshFactors()
    val shownFactors = visibleExperienceFactors(guide, showAllFactors)
    val resolvedPrice = remember(guide, strings.language.code) { resolveAdmissionPriceTier(guide, strings) }
    val sources = remember(guide) {
        buildList {
            if (freshProfile) addAll(guide.sourceUrls)
            allFactors.forEach { addAll(it.sourceUrls) }
            guide.variants.forEach { variant -> addAll(variant.sourceUrls); variant.factors.forEach { addAll(it.sourceUrls) } }
        }.distinct()
    }
    val oldestVerified = remember(guide) {
        buildList {
            if (freshProfile) guide.verifiedOn?.let { add(it) }
            allFactors.forEach { add(it.verifiedOn) }
            guide.variants.forEach { variant -> add(variant.verifiedOn); variant.factors.forEach { add(it.verifiedOn) } }
        }.minOrNull()
    }

    val detourChip: (@Composable () -> Unit)? = if (freshProfile) guide.detourWorthiness?.let { detour ->
        {
            val (bg, fg) = detourContainer(detour)
            Surface(
                shape = RoundedCornerShape(50),
                color = if (fg == Color.Unspecified) MaterialTheme.colorScheme.secondaryContainer else bg,
                modifier = Modifier.testTag("place-experience-detour"),
            ) {
                Text(
                    strings.text(UiTextExperience.detourKey(detour)),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (fg == Color.Unspecified) MaterialTheme.colorScheme.onSecondaryContainer else fg,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                )
            }
        }
    } else null

    EntitySection(
        title = strings.text(UiTextExperience.TITLE),
        modifier = modifier.testTag("place-experience-card"),
        trailing = detourChip,
    ) {
        if (freshProfile) {
            val hasSeason = seasonChartMonths(guide).any { it != io.tripventory.shared.experience.SeasonTimingVerdict.UNKNOWN }
            val hasTelemetry = guide.typicalDuration != null || guide.reliability != null || resolvedPrice != null
            val hasRightColumn = guide.bestTimeOfDay != null || hasTelemetry
            BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-guide-overview")) {
                val wideBento = maxWidth >= 680.dp && hasSeason && hasRightColumn
                if (wideBento) {
                    // Both responsive charts use BoxWithConstraints. Measure columns normally,
                    // rather than querying unsupported intrinsic heights from chart layouts.
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(Modifier.weight(1.25f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ExperienceSeasonChart(guide = guide, currentMonth = currentMonth)
                            resolvedPrice?.let { PriceTierTelemetryTile(it) }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            guide.bestTimeOfDay?.let { ExperienceDaypartChart(it) }
                            if (guide.typicalDuration != null || guide.reliability != null) {
                                ExperienceTelemetryRow(guide)
                            }
                        }
                    }
                } else {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        ExperienceSeasonChart(guide = guide, currentMonth = currentMonth)
                        guide.bestTimeOfDay?.let { ExperienceDaypartChart(it) }
                        if (guide.typicalDuration != null || guide.reliability != null) {
                            ExperienceTelemetryRow(guide)
                        }
                        resolvedPrice?.let { PriceTierTelemetryTile(it) }
                    }
                }
            }
            ExperienceHourWindowChart(allFactors)
        } else {
            resolvedPrice?.let { PriceTierTelemetryTile(it) }
        }

        if (allFactors.isNotEmpty()) {
            if (freshProfile) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.24f))
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    strings.text(UiTextExperience.KEY_FACTORS),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(
                        strings.integer(allFactors.size.toLong()),
                        style = MaterialTheme.typography.labelSmall,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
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
                    modifier = Modifier.heightIn(min = 40.dp).testTag("place-experience-factors-toggle"),
                ) {
                    Text(
                        if (showAllFactors) {
                            strings.text(UiTextExperience.SHOW_FEWER_FACTORS)
                        } else {
                            strings.text(UiTextExperience.SHOW_ALL_FACTORS, hiddenCount)
                        },
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }

        val hasNotes = (freshProfile && listOf(guide.signatureExperience, guide.proTip, guide.bestViewpoint).any { !it.isNullOrBlank() }) ||
            allFactors.any { !it.detail.isNullOrBlank() }

        // Single unified hairline-separated disclosure card instead of 5 chunky stacked accordions.
        ExperienceDrawerGroup {
            var hasPrecedingRow = false
            if (guide.variants.isNotEmpty()) {
                ExperienceDrawerRow(
                    title = strings.text(UiTextExperience.VARIANTS),
                    icon = StatIcons.Explore,
                    expanded = showVariants,
                    tag = "experience-variants-toggle",
                    badge = strings.integer(guide.variants.size.toLong()),
                    showTopDivider = false,
                    onToggle = {
                        if (showVariants) focus.clearFocus(force = true)
                        showVariants = !showVariants
                    },
                ) {
                    BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-variant-grid")) {
                        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                        val columns = if (effectiveWidth >= 640f) 2 else 1
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            guide.variants.chunked(columns).forEach { rowItems ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    rowItems.forEach { variant ->
                                        ExperienceVariantTile(variant = variant, strings = strings, modifier = Modifier.weight(1f))
                                    }
                                    if (rowItems.size < columns) Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
                hasPrecedingRow = true
            }

            ExperiencePlanningDrawerRows(
                guide = guide,
                score = score,
                currentMonth = currentMonth,
                exploreStore = exploreStore,
                showTopDivider = hasPrecedingRow,
            )

            if (hasNotes) {
                ExperienceDrawerRow(
                    title = strings.text(UiTextExperience.LOCAL_NOTES),
                    icon = StatIcons.Info,
                    expanded = showNotes,
                    tag = "place-experience-notes-toggle",
                    showTopDivider = true,
                    onToggle = {
                        if (showNotes) focus.clearFocus(force = true)
                        showNotes = !showNotes
                    },
                ) {
                    guide.signatureExperience?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("place-experience-signature"))
                    }
                    guide.bestViewpoint?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                        ExperienceCalloutRow(StatIcons.Place, strings.text(UiTextExperience.BEST_VIEWPOINT), it, MaterialTheme.colorScheme.primary, "place-experience-viewpoint")
                    }
                    guide.proTip?.takeUnless { guide.stale }?.takeIf { it.isNotBlank() }?.let {
                        ExperienceCalloutRow(StatIcons.Info, strings.text(UiTextExperience.PRO_TIP), it, TripventorySemanticColors.achievement, "place-experience-pro-tip")
                    }
                    allFactors.forEach { factor ->
                        factor.detail?.takeIf { it.isNotBlank() }?.let {
                            ExperienceCalloutRow(
                                ExperienceGlyphs.factor(factor.code),
                                strings.text(UiTextExperience.factorKey(factor.code)),
                                it,
                                MaterialTheme.colorScheme.onSurfaceVariant,
                                "experience-factor-note-${factor.code.name.lowercase()}",
                            )
                        }
                    }
                }
            }

            if (sources.isNotEmpty()) {
                ExperienceDrawerRow(
                    title = strings.text(if (showSources) UiTextExperience.SOURCES_HIDE else UiTextExperience.SOURCES_SHOW),
                    icon = StatIcons.Public,
                    expanded = showSources,
                    tag = "place-experience-sources-toggle",
                    badge = strings.integer(sources.size.toLong()),
                    showTopDivider = true,
                    onToggle = {
                        if (showSources) focus.clearFocus(force = true)
                        showSources = !showSources
                    },
                ) {
                    Column(
                        Modifier.fillMaxWidth().testTag("place-experience-sources"),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        oldestVerified?.let { date ->
                            Text(
                                strings.text(UiTextExperience.OLDEST_VERIFIED_ON, date),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                        val uriHandler = LocalUriHandler.current
                        sources.forEach { url ->
                            TextButton(onClick = { runCatching { uriHandler.openUri(url) } }, modifier = Modifier.heightIn(min = 40.dp)) {
                                Text(sourceDisplayLabel(url), style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { contentDescription = url })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ExperienceTelemetryRow(guide: ExperienceGuideDto) {
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        if (effectiveWidth < 250f) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                guide.typicalDuration?.let { DurationTelemetryTile(it, Modifier.fillMaxWidth()) }
                guide.reliability?.let { ReliabilityTelemetryTile(it, Modifier.fillMaxWidth()) }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                guide.typicalDuration?.let { DurationTelemetryTile(it, Modifier.weight(1f).fillMaxHeight()) }
                guide.reliability?.let { ReliabilityTelemetryTile(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
    }
}

/** Specific reusable titles take precedence over broad categories, without parsing local prose. */
internal fun experienceVariantTitle(variant: ExperienceVariantDto, strings: UiStrings): String =
    strings.text(variant.label?.let(UiTextExperience::variantLabelKey) ?: UiTextExperience.variantKey(variant.kind))

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ExperienceVariantTile(
    variant: ExperienceVariantDto,
    strings: UiStrings,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().testTag("experience-variant-${variant.variantId}"),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(
                    Modifier.size(26.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(StatIcons.Explore, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(14.dp))
                }
                Text(
                    experienceVariantTitle(variant, strings),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
            }

            val hasBadges = variant.typicalDuration != null || variant.bestTimeOfDay != null || variant.bestMonths.isNotEmpty() || variant.avoidMonths.isNotEmpty()
            if (hasBadges) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    variant.typicalDuration?.let {
                        VariantPill(formatDurationRange(it, strings), MaterialTheme.colorScheme.primary)
                    }
                    variant.bestTimeOfDay?.let {
                        VariantPill(strings.text(UiTextExperience.timeOfDayKey(it)), MaterialTheme.colorScheme.secondary)
                    }
                    variant.bestMonths.takeIf { it.isNotEmpty() }?.let {
                        VariantPill(formatMonthRanges(it, strings), TripventorySemanticColors.success)
                    }
                    variant.avoidMonths.takeIf { it.isNotEmpty() }?.let {
                        VariantPill("${strings.text(UiTextExperience.AVOID_MONTHS)}: ${formatMonthRanges(it, strings)}", TripventorySemanticColors.warning)
                    }
                }
            }

            variant.signatureExperience?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
            }
            variant.proTip?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            variant.bestViewpoint?.takeIf { it.isNotBlank() }?.let {
                ExperienceCalloutRow(StatIcons.Place, strings.text(UiTextExperience.BEST_VIEWPOINT), it, MaterialTheme.colorScheme.primary, "variant-viewpoint-${variant.variantId}")
            }

            if (variant.factors.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    variant.factors.forEach { factor ->
                        ExperienceFactorCard(factor = factor, strings = strings, containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.72f))
                    }
                    variant.factors.forEach { factor ->
                        factor.detail?.takeIf { it.isNotBlank() }?.let {
                            Text(
                                "${strings.text(UiTextExperience.factorKey(factor.code))}: $it",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VariantPill(text: String, accent: Color) {
    Surface(
        shape = RoundedCornerShape(50),
        color = accent.copy(alpha = 0.14f),
    ) {
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontSize = 10.sp,
            color = accent,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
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
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Box(
            Modifier.size(26.dp).background(tint.copy(alpha = 0.14f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(14.dp), tint = tint)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = tint, fontWeight = FontWeight.SemiBold)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}

internal fun sourceDisplayLabel(url: String): String {
    val host = url.substringAfter("://").substringBefore('/').substringBefore('?').removePrefix("www.")
    val segment = url.substringBefore('?').substringBefore('#').trimEnd('/').substringAfterLast('/')
        .replace('-', ' ').replace('_', ' ').take(70)
    return if (segment == host || segment.isBlank() || segment.all { it.isDigit() }) host else "$host · $segment"
}

@Composable
private fun ExperienceFactorGrid(factors: List<ExperienceFactorDto>, strings: UiStrings) {
    if (factors.isEmpty()) return
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("experience-factor-grid")) {
        val columns = if (maxWidth >= 640.dp) 2 else 1
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            factors.chunked(columns).forEach { line ->
                Row(
                    Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    line.forEach { factor ->
                        ExperienceFactorCard(
                            factor = factor,
                            strings = strings,
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    if (line.size < columns) Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun ExperienceFactorCard(
    factor: ExperienceFactorDto,
    strings: UiStrings,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
) {
    val readout = experienceFactorReadout(factor, strings)
    val inactive = factor.factState == FactorFactState.ABSENT || factor.factState == FactorFactState.NOT_APPLICABLE ||
        (!readout.showImpact && factor.factState == null && factor.measurement == null)
    val accent = if (inactive) MaterialTheme.colorScheme.onSurfaceVariant else {
        polarityAccent(factor.polarity, factor.severity, MaterialTheme.colorScheme.primary.copy(alpha = 0.78f))
    }
    val a11ySummary = if (readout.showImpact) {
        "${strings.text(UiTextExperience.polarityKey(factor.polarity))}: ${readout.title} (${strings.text(UiTextExperience.SEVERITY_PREFIX, readout.value)})"
    } else "${readout.title}: ${readout.value}"

    Surface(
        modifier = modifier
            .semantics { contentDescription = a11ySummary }
            .testTag("place-experience-factor-${factor.code.name.lowercase()}"),
        shape = RoundedCornerShape(12.dp),
        color = containerColor,
    ) {
        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(3.dp).fillMaxHeight().background(accent))
            Row(
                Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(30.dp).background(accent.copy(alpha = 0.14f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ExperienceGlyphs.factor(factor.code), contentDescription = null, modifier = Modifier.size(16.dp), tint = accent)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        readout.title,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    if (!readout.showImpact) {
                        Text(
                            readout.value,
                            style = MaterialTheme.typography.labelMedium,
                            color = accent,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
                if (readout.showImpact) {
                    Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        ImpactSignalMeter(severity = factor.severity, accent = accent)
                        Text(
                            readout.value,
                            style = MaterialTheme.typography.labelSmall,
                            color = accent,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}
