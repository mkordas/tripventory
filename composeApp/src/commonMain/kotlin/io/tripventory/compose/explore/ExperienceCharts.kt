package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.DurationRangeDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.ExperienceReliability
import io.tripventory.shared.api.ExperienceSummaryDto
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.FactorSeverity
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension
import io.tripventory.shared.api.VisitTimeOfDay
import io.tripventory.shared.experience.ConstraintFit
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.SeasonTimingVerdict
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

internal val SightDimensionChartAccents = listOf(
    Color(0xFFE5B65F),
    Color(0xFFB29BE5),
    Color(0xFF82AFDD),
    Color(0xFFDE91B6),
    Color(0xFF75C9AF),
)

/** Normalized bar height for qualitative 12-month spectrum (never implies unmeasured probability). */
internal fun seasonBarHeightFraction(verdict: SeasonTimingVerdict): Float = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> 1.0f
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> 0.62f
    else -> 0.14f
}

/** Normalized horizontal start/end span (`0f..1f`) along the 6-phase diurnal horizon arc. */
internal fun daypartArcPosition(timing: VisitTimeOfDay): Pair<Float, Float> = when (timing) {
    VisitTimeOfDay.DAWN -> 0.04f to 0.04f
    VisitTimeOfDay.OPENING -> 0.10f to 0.24f
    VisitTimeOfDay.MORNING -> 0.24f to 0.24f
    VisitTimeOfDay.MIDDAY -> 0.44f to 0.44f
    VisitTimeOfDay.AFTERNOON -> 0.64f to 0.64f
    VisitTimeOfDay.GOLDEN_HOUR -> 0.80f to 0.80f
    VisitTimeOfDay.NIGHT -> 0.96f to 0.96f
    VisitTimeOfDay.ANY -> 0.04f to 0.96f
}

/** Normalized `[start, end]` span on a `0..scaleMax` minute bar, clamped so long visits remain legible. */
internal fun durationScaleSpan(minMinutes: Int, maxMinutes: Int, scaleMax: Int = 360): Pair<Float, Float> {
    val ceiling = scaleMax.coerceAtLeast(1).toFloat()
    val start = (minMinutes / ceiling).coerceIn(0f, 0.94f)
    val end = (maxMinutes / ceiling).coerceIn(start + 0.06f, 1f)
    return start to end
}

/** Discrete 1..4 signal level for reliability pip gauges. */
internal fun reliabilitySignalLevel(reliability: ExperienceReliability): Int = when (reliability) {
    ExperienceReliability.CONSISTENT -> 4
    ExperienceReliability.SEASONAL -> 3
    ExperienceReliability.WEATHER_DEPENDENT -> 2
    ExperienceReliability.RARE_CONDITIONS -> 1
}

/** Discrete 1..4 signal level for factor severity bars. */
internal fun impactSignalLevel(severity: FactorSeverity): Int = when (severity) {
    FactorSeverity.LOW -> 1
    FactorSeverity.MODERATE -> 2
    FactorSeverity.HIGH -> 3
    FactorSeverity.CRITICAL -> 4
}

/** Normalized radius (`0f..1f`) for radar pentagon vertices from a `0..1000` SightScore criterion. */
internal fun radarVertexFraction(value: Int): Float = (value / 1000f).coerceIn(0f, 1f)

@Composable
private fun verdictColor(verdict: SeasonTimingVerdict): Color = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> TripventorySemanticColors.success
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> TripventorySemanticColors.warning
    else -> MaterialTheme.colorScheme.outlineVariant
}

private fun verdictMarker(verdict: SeasonTimingVerdict): String = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> "+"
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> "!"
    else -> "–"
}

private fun verdictLabelKey(verdict: SeasonTimingVerdict): String = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> UiTextExperience.BEST_MONTHS
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> UiTextExperience.AVOID_MONTHS
    else -> UiTextExperience.SEASON_UNRATED
}

@Composable
internal fun constraintTint(fit: ConstraintFit): Color = when (fit) {
    ConstraintFit.WITHIN -> TripventorySemanticColors.success
    ConstraintFit.MAY_EXCEED -> TripventorySemanticColors.warning
    ConstraintFit.EXCEEDS -> MaterialTheme.colorScheme.error
    ConstraintFit.UNKNOWN -> MaterialTheme.colorScheme.onSurfaceVariant
}

/** Draws a rounded vertical seasonal pillar with non-color diagonal hatch on caution states. */
@Composable
private fun SeasonPillarCanvas(
    verdict: SeasonTimingVerdict,
    highlighted: Boolean,
    barHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val success = TripventorySemanticColors.success
    val warning = TripventorySemanticColors.warning
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    val baseLineColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    Canvas(modifier.height(barHeight)) {
        val w = size.width
        val h = size.height
        drawLine(
            color = baseLineColor,
            start = Offset(0f, h - 1f),
            end = Offset(w, h - 1f),
            strokeWidth = 1.5f,
        )
        val fraction = seasonBarHeightFraction(verdict)
        val fillH = (h * fraction).coerceAtLeast(if (verdict == SeasonTimingVerdict.UNKNOWN) 5.dp.toPx() else 12.dp.toPx())
        val top = h - fillH
        val barWidth = (w * 0.72f).coerceIn(8.dp.toPx().coerceAtMost(w), w)
        val left = (w - barWidth) / 2f
        val radius = (barWidth / 2f).coerceAtMost(6.dp.toPx())
        val corner = CornerRadius(radius, radius)

        when (verdict) {
            SeasonTimingVerdict.PEAK_WINDOW -> {
                val baseColor = if (highlighted) primary else success
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        colors = listOf(baseColor.copy(alpha = 0.96f), baseColor.copy(alpha = 0.36f)),
                        startY = top,
                        endY = h,
                    ),
                    topLeft = Offset(left, top),
                    size = Size(barWidth, fillH),
                    cornerRadius = corner,
                )
                drawLine(
                    color = baseColor,
                    start = Offset(left + 2f, top + 1.5f),
                    end = Offset(left + barWidth - 2f, top + 1.5f),
                    strokeWidth = 2.5f,
                    cap = StrokeCap.Round,
                )
            }
            SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> {
                val baseColor = if (highlighted) primary else warning
                val barPath = Path().apply {
                    addRoundRect(
                        androidx.compose.ui.geometry.RoundRect(
                            left = left,
                            top = top,
                            right = left + barWidth,
                            bottom = h,
                            topLeftCornerRadius = corner,
                            topRightCornerRadius = corner,
                        ),
                    )
                }
                drawPath(
                    path = barPath,
                    brush = Brush.verticalGradient(
                        colors = listOf(baseColor.copy(alpha = 0.42f), baseColor.copy(alpha = 0.16f)),
                        startY = top,
                        endY = h,
                    ),
                )
                clipPath(barPath) {
                    val step = 6.dp.toPx()
                    var x = left - fillH
                    while (x < left + barWidth + fillH) {
                        drawLine(
                            color = baseColor.copy(alpha = 0.6f),
                            start = Offset(x, h),
                            end = Offset(x + fillH, top),
                            strokeWidth = 1.6.dp.toPx(),
                        )
                        x += step
                    }
                }
                drawLine(
                    color = baseColor.copy(alpha = 0.95f),
                    start = Offset(left + 1.5f, top + 1.5f),
                    end = Offset(left + barWidth - 1.5f, top + 1.5f),
                    strokeWidth = 2.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
            else -> {
                val dashH = 5.dp.toPx()
                val dashColor = if (highlighted) primary.copy(alpha = 0.8f) else muted
                drawRoundRect(
                    color = dashColor,
                    topLeft = Offset(left, h - dashH),
                    size = Size(barWidth, dashH),
                    cornerRadius = CornerRadius(dashH / 2f, dashH / 2f),
                )
            }
        }
    }
}

/**
 * 12-month qualitative seasonal spectrum chart (read-only continuous year strip or interactive
 * optimizer selector). Never fabricates probabilities for unassessed months.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceSeasonSpectrum(
    guide: ExperienceGuideDto,
    selected: Int? = null,
    currentMonth: Int? = null,
    onSelect: ((Int) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val months = seasonChartMonths(guide)
    if (months.all { it == SeasonTimingVerdict.UNKNOWN } && onSelect == null) return
    val isInteractive = onSelect != null
    val containerColor = if (isInteractive) Color.Transparent else MaterialTheme.colorScheme.surfaceContainer
    val outerPad = if (isInteractive) 0.dp else 14.dp
    val bestSummary = if (!guide.stale && guide.bestMonths.isNotEmpty()) formatMonthRanges(guide.bestMonths, strings) else null
    val avoidSummary = if (!guide.stale && guide.avoidMonths.isNotEmpty()) formatMonthRanges(guide.avoidMonths, strings) else null

    Surface(
        modifier = modifier.fillMaxWidth().testTag(if (isInteractive) "experience-optimizer-season-chart" else "experience-season-chart"),
        shape = RoundedCornerShape(16.dp),
        color = containerColor,
    ) {
        Column(Modifier.padding(outerPad), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!isInteractive) {
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(StatIcons.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Text(strings.text(UiTextExperience.SEASON_CHART), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        bestSummary?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.success, fontWeight = FontWeight.SemiBold)
                        }
                        avoidSummary?.let {
                            Text("! $it", style = MaterialTheme.typography.labelMedium, color = TripventorySemanticColors.warning, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = if (isInteractive) {
                    when {
                        effectiveWidth >= 680f -> 12
                        effectiveWidth >= 300f -> 6
                        else -> 4
                    }
                } else {
                    if (effectiveWidth >= 300f) 12 else 6
                }
                val isCompactYear = !isInteractive && columns == 12 && effectiveWidth < 460f
                val gap = if (columns == 12) 4.dp else 6.dp
                Column(verticalArrangement = Arrangement.spacedBy(if (isInteractive) 6.dp else 8.dp)) {
                    (1..12).chunked(columns).forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                            line.forEach { month ->
                                val verdict = months[month - 1]
                                val highlighted = selected == month
                                val isCurrent = currentMonth == month && !isInteractive
                                val monthName = strings.shortMonthName(month)
                                val label = strings.text(verdictLabelKey(verdict))
                                val description = "$monthName: $label"
                                val markerTint = when (verdict) {
                                    SeasonTimingVerdict.PEAK_WINDOW -> TripventorySemanticColors.success
                                    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> TripventorySemanticColors.warning
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                                }
                                if (!isInteractive) {
                                    Column(
                                        Modifier.weight(1f)
                                            .semantics { contentDescription = description }
                                            .testTag("experience-season-month-$month"),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(
                                            verdictMarker(verdict),
                                            color = markerTint,
                                            fontSize = if (isCompactYear) 10.sp else 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            lineHeight = 12.sp,
                                        )
                                        SeasonPillarCanvas(verdict = verdict, highlighted = false, barHeight = 42.dp, modifier = Modifier.fillMaxWidth())
                                        Text(
                                            monthName,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontSize = if (isCompactYear) 10.sp else 11.sp,
                                            color = if (verdict == SeasonTimingVerdict.UNKNOWN) {
                                                MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                            fontWeight = if (isCurrent || verdict == SeasonTimingVerdict.PEAK_WINDOW) FontWeight.SemiBold else FontWeight.Normal,
                                            maxLines = 1,
                                            softWrap = false,
                                            textAlign = TextAlign.Center,
                                        )
                                        Box(
                                            Modifier.size(4.dp).background(
                                                if (isCurrent) MaterialTheme.colorScheme.primary else Color.Transparent,
                                                CircleShape,
                                            ),
                                        )
                                    }
                                } else {
                                    Surface(
                                        onClick = { onSelect(month) },
                                        modifier = Modifier.weight(1f).heightIn(min = 54.dp)
                                            .semantics { contentDescription = description }
                                            .testTag("experience-month-$month"),
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (highlighted) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = if (highlighted) BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary) else null,
                                    ) {
                                        Column(
                                            Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(3.dp),
                                        ) {
                                            SeasonPillarCanvas(verdict = verdict, highlighted = highlighted, barHeight = 18.dp, modifier = Modifier.fillMaxWidth())
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                Text(
                                                    verdictMarker(verdict),
                                                    color = if (highlighted) MaterialTheme.colorScheme.primary else markerTint,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                )
                                                Text(
                                                    monthName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontSize = 10.sp,
                                                    color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                                                    fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Medium,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (!isInteractive) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    listOf(SeasonTimingVerdict.PEAK_WINDOW, SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.UNKNOWN).forEach { verdict ->
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            Box(
                                Modifier.size(width = 10.dp, height = if (verdict == SeasonTimingVerdict.UNKNOWN) 4.dp else 10.dp)
                                    .background(verdictColor(verdict).copy(alpha = if (verdict == SeasonTimingVerdict.UNKNOWN) 0.55f else 0.9f), RoundedCornerShape(3.dp)),
                            )
                            Text(
                                "${verdictMarker(verdict)} ${strings.text(verdictLabelKey(verdict))}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Smooth solar horizon arc covering all 8 [VisitTimeOfDay] recommendations.
 * Relative recommendations (`OPENING`, `ANY`) highlight spans rather than fabricating fixed hours.
 */
@Composable
internal fun ExperienceDaypartArc(timing: VisitTimeOfDay, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val gold = TripventorySemanticColors.achievement
    val trackMuted = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val horizonColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    val (spanStart, spanEnd) = daypartArcPosition(timing)
    val recommended = strings.text(UiTextExperience.timeOfDayKey(timing))

    Surface(
        modifier = modifier.fillMaxWidth().testTag("experience-daypart-chart"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    if (timing == VisitTimeOfDay.NIGHT) StatIcons.DarkMode else StatIcons.Timer,
                    contentDescription = null,
                    tint = primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(strings.text(UiTextExperience.DAYPART_CHART), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(recommended, style = MaterialTheme.typography.titleMedium, color = primary, fontWeight = FontWeight.Bold)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val arcHeight = if (effectiveWidth >= 460f) 70.dp else 58.dp
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(arcHeight)) {
                        val padX = 12.dp.toPx()
                        val usableW = (size.width - padX * 2f).coerceAtLeast(1f)
                        val baselineY = size.height - 8.dp.toPx()
                        val amplitude = (size.height - 20.dp.toPx()).coerceAtLeast(12.dp.toPx())

                        fun pointAt(t: Float): Offset {
                            val clamped = t.coerceIn(0f, 1f)
                            val x = padX + usableW * clamped
                            val y = baselineY - sin(clamped * PI).toFloat() * amplitude
                            return Offset(x, y)
                        }

                        // Subtle horizon line.
                        drawLine(horizonColor, Offset(padX, baselineY), Offset(padX + usableW, baselineY), strokeWidth = 1.dp.toPx())

                        // Ambient diurnal arc path.
                        val samples = 64
                        val arcPath = Path().apply {
                            val p0 = pointAt(0f)
                            moveTo(p0.x, p0.y)
                            for (i in 1..samples) lineTo(pointAt(i / samples.toFloat()).x, pointAt(i / samples.toFloat()).y)
                        }
                        drawPath(
                            path = arcPath,
                            brush = Brush.horizontalGradient(
                                colors = listOf(primary.copy(alpha = 0.28f), gold.copy(alpha = 0.35f), primary.copy(alpha = 0.28f)),
                                startX = padX,
                                endX = padX + usableW,
                            ),
                            style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round),
                        )

                        // Six phase anchor ticks along the arc.
                        val phaseTicks = listOf(0.04f, 0.24f, 0.44f, 0.64f, 0.80f, 0.96f)
                        phaseTicks.forEach { t ->
                            val pt = pointAt(t)
                            drawCircle(trackMuted, radius = 2.5.dp.toPx(), center = pt)
                        }

                        if (spanEnd > spanStart) {
                            val segPath = Path().apply {
                                val startPt = pointAt(spanStart)
                                moveTo(startPt.x, startPt.y)
                                val steps = 36
                                for (i in 1..steps) {
                                    val t = spanStart + (spanEnd - spanStart) * (i / steps.toFloat())
                                    val p = pointAt(t)
                                    lineTo(p.x, p.y)
                                }
                            }
                            drawPath(segPath, primary.copy(alpha = 0.25f), style = Stroke(width = 11.dp.toPx(), cap = StrokeCap.Round))
                            drawPath(segPath, primary, style = Stroke(width = 4.dp.toPx(), cap = StrokeCap.Round))
                            if (timing == VisitTimeOfDay.OPENING) {
                                val gate = pointAt(spanStart)
                                drawLine(primary.copy(alpha = 0.55f), gate, Offset(gate.x, baselineY), strokeWidth = 1.5.dp.toPx())
                                drawCircle(primary.copy(alpha = 0.28f), radius = 12.dp.toPx(), center = gate)
                                drawCircle(primary, radius = 5.5.dp.toPx(), center = gate)
                                drawCircle(Color(0xFF101522), radius = 2.dp.toPx(), center = gate)
                            } else {
                                listOf(spanStart, spanEnd).forEach { cap ->
                                    val cp = pointAt(cap)
                                    drawCircle(primary, radius = 4.dp.toPx(), center = cp)
                                }
                            }
                        } else {
                            val beacon = pointAt(spanStart)
                            drawLine(primary.copy(alpha = 0.45f), beacon, Offset(beacon.x, baselineY), strokeWidth = 1.5.dp.toPx())
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(primary.copy(alpha = 0.45f), Color.Transparent),
                                    center = beacon,
                                    radius = 16.dp.toPx(),
                                ),
                                radius = 16.dp.toPx(),
                                center = beacon,
                            )
                            drawCircle(primary, radius = 6.dp.toPx(), center = beacon)
                            drawCircle(Color(0xFFE0E6FF), radius = 2.4.dp.toPx(), center = beacon)
                        }
                    }

                    val axisParts = if (effectiveWidth >= 460f) {
                        listOf(
                            VisitTimeOfDay.DAWN, VisitTimeOfDay.MORNING, VisitTimeOfDay.MIDDAY,
                            VisitTimeOfDay.AFTERNOON, VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.NIGHT,
                        )
                    } else {
                        listOf(VisitTimeOfDay.DAWN, VisitTimeOfDay.MIDDAY, VisitTimeOfDay.NIGHT)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        axisParts.forEach { part ->
                            val isActive = part == timing || (timing == VisitTimeOfDay.ANY)
                            Text(
                                strings.text(UiTextExperience.timeOfDayKey(part)),
                                style = MaterialTheme.typography.labelSmall,
                                fontSize = 10.sp,
                                color = if (isActive) primary else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
                                fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Source-backed 24-hour clock ruler with minor hourly ticks and luminous interval capsule. */
