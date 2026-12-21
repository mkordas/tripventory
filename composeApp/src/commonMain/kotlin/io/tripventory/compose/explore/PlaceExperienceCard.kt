package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DetourWorthiness
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorDto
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
        !minHours && !maxHours -> strings.text(UiTextExperience.DURATION_MINUTES_RANGE, min, max)
        else -> strings.text(
            UiTextExperience.DURATION_MIXED_RANGE,
            if (minHours) strings.text(UiTextExperience.DURATION_HOURS, min / 60) else strings.text(UiTextExperience.DURATION_MINUTES, min),
            if (maxHours) strings.text(UiTextExperience.DURATION_HOURS, max / 60) else strings.text(UiTextExperience.DURATION_MINUTES, max),
        )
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
    FactorPolarity.DIMINISHES -> if (severity == FactorSeverity.CRITICAL) TripventorySemanticColors.warning else TripventorySemanticColors.warning.copy(alpha = 0.88f)
}

private fun detourContainer(level: DetourWorthiness): Pair<Color, Color> = when (level) {
    DetourWorthiness.WORLD_JOURNEY -> TripventorySemanticColors.achievementContainer to TripventorySemanticColors.onAchievementContainer
    DetourWorthiness.MAJOR_DETOUR -> TripventorySemanticColors.successContainer to TripventorySemanticColors.onSuccessContainer
    DetourWorthiness.WORTH_A_STOP,
    DetourWorthiness.IF_PASSING_BY,
    DetourWorthiness.SKIP_OR_NICHE,
    -> TripventorySemanticColors.successContainer.copy(alpha = 0.45f) to Color.Unspecified
}

/** Progressive-disclosure *Plan your visit* card rendered on canonical attraction detail pages. */
@OptIn(ExperimentalLayoutApi::class)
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
    var showSources by remember(guide.attractionId) { mutableStateOf(false) }
    var showNotes by remember(guide.attractionId) { mutableStateOf(false) }

    val freshProfile = !guide.stale
    var optimizing by remember(guide.attractionId) { mutableStateOf(false) }
    val allFactors = guide.freshFactors()
    val shownFactors = visibleExperienceFactors(guide, showAllFactors)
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
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (fg == Color.Unspecified) MaterialTheme.colorScheme.onSecondaryContainer else fg,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
            if (!optimizing) ExperienceSeasonChart(guide)
            val timing: @Composable () -> Unit = {
                if (guide.typicalDuration != null || guide.reliability != null) {
                    FlowRow(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        guide.typicalDuration?.let { duration ->
                            ExperienceMetaChip(
                                label = strings.text(UiTextExperience.DURATION),
                                value = formatDurationRange(duration, strings),
                                accent = MaterialTheme.colorScheme.primary,
                                tag = "place-experience-timing",
                            )
                        }
                        guide.reliability?.let { reliability ->
                            ExperienceMetaChip(
                                label = strings.text(UiTextExperience.RELIABILITY_LABEL),
                                value = strings.text(UiTextExperience.reliabilityKey(reliability)),
                                accent = MaterialTheme.colorScheme.secondary,
                                tag = "place-experience-reliability",
                            )
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val daypart = guide.bestTimeOfDay
                val hasTiming = guide.typicalDuration != null || guide.reliability != null
                val width = maxWidth.value / androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
                if (width >= 720f && daypart != null && hasTiming) {
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1.35f)) { ExperienceDaypartChart(daypart) }
                        Column(Modifier.weight(1f)) { timing() }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        daypart?.let { ExperienceDaypartChart(it) }
                        timing()
                    }
                }
            }
            ExperienceHourWindowChart(allFactors)
        }

        if (allFactors.isNotEmpty()) {
            if (freshProfile) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
            Text(
                strings.text(UiTextExperience.KEY_FACTORS),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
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

        if (guide.variants.isNotEmpty()) {
            var showVariants by remember(guide.attractionId) { mutableStateOf(false) }
            ExperienceDisclosure(strings.text(UiTextExperience.VARIANTS), StatIcons.Explore, showVariants, "experience-variants-toggle") {
                if (showVariants) focus.clearFocus(force = true)
                showVariants = !showVariants
            }
            if (showVariants) guide.variants.forEach { variant ->
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.text(UiTextExperience.variantKey(variant.kind)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                    variant.signatureExperience?.let { Text(it) }
                    variant.bestMonths.takeIf { it.isNotEmpty() }?.let { Text(formatMonthRanges(it, strings)) }
                    variant.avoidMonths.takeIf { it.isNotEmpty() }?.let {
                        Text(strings.text(UiTextExperience.AVOID_MONTHS) + ": " + formatMonthRanges(it, strings))
                    }
                    variant.bestTimeOfDay?.let { Text(strings.text(UiTextExperience.timeOfDayKey(it))) }
                    variant.typicalDuration?.let { Text(formatDurationRange(it, strings)) }
                    variant.proTip?.let { Text(it) }
                    variant.bestViewpoint?.let { Text(it) }
                    ExperienceFactorGrid(variant.factors, strings)
                    variant.factors.forEach { factor ->
                        factor.detail?.takeIf { it.isNotBlank() }?.let {
                            Text(strings.text(UiTextExperience.factorKey(factor.code)) + ": " + it, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                }
            }
        }

        ExperiencePlanningTools(guide, score, currentMonth, exploreStore, optimizing) { optimizing = !optimizing }

        if ((freshProfile && listOf(guide.signatureExperience, guide.proTip, guide.bestViewpoint).any { !it.isNullOrBlank() }) || allFactors.any { !it.detail.isNullOrBlank() }) {
            ExperienceDisclosure(strings.text(UiTextExperience.LOCAL_NOTES), StatIcons.Info, showNotes, "place-experience-notes-toggle") {
                if (showNotes) focus.clearFocus(force = true)
                showNotes = !showNotes
            }
            if (showNotes) {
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
                        ExperienceCalloutRow(ExperienceGlyphs.factor(factor.code), strings.text(UiTextExperience.factorKey(factor.code)), it, MaterialTheme.colorScheme.onSurfaceVariant, "experience-factor-note-${factor.code.name.lowercase()}")
                    }
                }
            }
        }

        if (sources.isNotEmpty()) {
            ExperienceDisclosure(
                strings.text(if (showSources) UiTextExperience.SOURCES_HIDE else UiTextExperience.SOURCES_SHOW),
                StatIcons.Public, showSources, "place-experience-sources-toggle",
            ) {
                if (showSources) focus.clearFocus(force = true)
                showSources = !showSources
            }
            if (showSources) {
                Column(
                    Modifier.fillMaxWidth().testTag("place-experience-sources"),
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
                        TextButton(onClick = { runCatching { uriHandler.openUri(url) } }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(sourceDisplayLabel(url), style = MaterialTheme.typography.bodySmall, modifier = Modifier.semantics { contentDescription = url })
                        }
                    }
                }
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
        val columns = when {
            factors.size == 1 -> 1
            maxWidth >= 864.dp && factors.size == 3 -> 3
            maxWidth >= 640.dp -> 2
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
    val accent = polarityAccent(factor.polarity, factor.severity, MaterialTheme.colorScheme.onSurfaceVariant)
    val polarityLabel = strings.text(UiTextExperience.polarityKey(factor.polarity))
    val factorLabel = strings.text(UiTextExperience.factorKey(factor.code))
    val severityLabel = strings.text(UiTextExperience.severityKey(factor.severity))
    val a11ySummary = "$polarityLabel: $factorLabel (${strings.text(UiTextExperience.SEVERITY_PREFIX, severityLabel)})"

    Row(
        Modifier.fillMaxWidth()
            .semantics { contentDescription = a11ySummary }
            .testTag("place-experience-factor-${factor.code.name.lowercase()}"),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = accent.copy(alpha = 0.16f),
            modifier = Modifier.padding(top = 2.dp),
        ) {
            Column(Modifier.padding(7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(ExperienceGlyphs.factor(factor.code), contentDescription = null, modifier = Modifier.size(22.dp), tint = accent)
                Text(polarityMarker(factor.polarity), color = accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    factorLabel,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    strings.text(UiTextExperience.SEVERITY_PREFIX, severityLabel),
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                )
            }
            val factLabel = when (factor.factState) {
                io.tripventory.shared.api.FactorFactState.ABSENT -> UiTextExperience.FACT_ABSENT
                io.tripventory.shared.api.FactorFactState.NOT_APPLICABLE -> UiTextExperience.FACT_NOT_APPLICABLE
                else -> null
            }
            factLabel?.let { Text(strings.text(it), style = MaterialTheme.typography.bodySmall) }
            factor.measurement?.let { measure ->
                val unit = measure.unit
                fun format(value: Long): String = when (unit) {
                    io.tripventory.shared.api.ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY -> formatLocalMinutes(value)
                    io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR -> {
                        val scale = measure.currencyScale ?: 0
                        val divisor = (1..scale).fold(1.0) { total, _ -> total * 10 }
                        "${strings.decimal(value / divisor, scale)} ${measure.currency.orEmpty()}"
                    }
                    else -> strings.integer(value)
                }
                val value = if (measure.minimum == measure.maximum) format(measure.minimum)
                    else "${format(measure.minimum)}–${format(measure.maximum)}"
                Text(
                    if (unit in setOf(io.tripventory.shared.api.ExperienceMeasureUnit.CURRENCY_MINOR, io.tripventory.shared.api.ExperienceMeasureUnit.COUNT)) value
                    else "$value ${strings.text(UiTextExperience.measureKey(unit))}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

        }
    }
}
