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
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.background
import androidx.compose.ui.unit.sp
import io.tripventory.shared.api.SightScoreDimension
import kotlin.math.abs
import kotlin.math.roundToLong
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import io.tripventory.shared.api.ExperienceFactorCategory
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceMeasureUnit
import io.tripventory.shared.api.FactorFactState
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.VisitTimeOfDay
import io.tripventory.shared.experience.MonthWindow
import io.tripventory.shared.experience.SeasonTimingVerdict

/** No colour or height represents a probability or a rating unless the source supplied one. */
internal fun seasonChartMonths(guide: ExperienceGuideDto): List<SeasonTimingVerdict> {
    val best = if (guide.stale) 0 else MonthWindow.toBitmask(guide.bestMonths)
    val avoid = if (guide.stale) 0 else MonthWindow.toBitmask(guide.avoidMonths)
    return (1..12).map { month ->
        when (val verdict = MonthWindow.assessVisitMonths(best, avoid, setOf(month))) {
            SeasonTimingVerdict.NEUTRAL -> SeasonTimingVerdict.UNKNOWN
            else -> verdict
        }
    }
}

private fun seasonLabel(verdict: SeasonTimingVerdict): String = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> UiTextExperience.BEST_MONTHS
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> UiTextExperience.AVOID_MONTHS
    else -> UiTextExperience.SEASON_UNRATED
}

internal fun spectrumColumns(effectiveWidth: Float) = when {
    effectiveWidth >= 204f -> 12
    effectiveWidth >= 112f -> 6
    else -> 4
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceSeasonChart(
    guide: ExperienceGuideDto, selected: Int? = null, currentMonth: Int? = null, onSelect: ((Int) -> Unit)? = null,
) {
    val strings = LocalUiStrings.current
    val months = seasonChartMonths(guide)
    if (months.all { it == SeasonTimingVerdict.UNKNOWN } && onSelect == null) return
    val brand = TripventorySemanticColors.success
    val caution = TripventorySemanticColors.warning
    Surface(
        Modifier.fillMaxWidth().testTag(if (onSelect == null) "experience-season-chart" else "experience-optimizer-season-chart"),
        shape = if (onSelect == null) RoundedCornerShape(16.dp) else RectangleShape,
        color = if (onSelect == null) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
    ) {
        Column(Modifier.padding(if (onSelect == null) 10.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(StatIcons.CalendarMonth, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
                Text(strings.text(UiTextExperience.SEASON_CHART), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (!guide.stale && guide.bestMonths.isNotEmpty()) {
                    RangeLabel(strings.text(UiTextExperience.BEST_MONTHS), formatMonthRanges(guide.bestMonths, strings), brand)
                }
                if (!guide.stale && guide.avoidMonths.isNotEmpty()) {
                    RangeLabel(strings.text(UiTextExperience.AVOID_MONTHS), formatMonthRanges(guide.avoidMonths, strings), caution)
                }
            }
            MonthSpectrum(months, null, selected, null, onSelect)
        }
    }
}

@Composable
private fun RangeLabel(label: String, value: String, tint: Color) {
    Surface(shape = RoundedCornerShape(50), color = tint.copy(alpha = 0.1f)) {
        Text("$label  $value", Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            color = tint, style = MaterialTheme.typography.labelMedium)
    }
}

/** Interactive cells merge the chart and its controls; counts are exact, qualitative states are not numeric scores. */
internal fun interactiveMonthColumns(effectiveWidth: Float): Int = when {
    effectiveWidth >= 624f -> 12
    effectiveWidth >= 312f -> 6
    effectiveWidth >= 208f -> 4
    effectiveWidth >= 156f -> 3
    else -> 2
}

@Composable
private fun MonthSpectrum(
    verdicts: List<SeasonTimingVerdict>?, counts: List<Int>?, chosen: Int?, currentMonth: Int?, onSelect: ((Int) -> Unit)?,
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val brand = scheme.primary
    val gold = TripventorySemanticColors.achievement
    val caution = TripventorySemanticColors.warning
    val success = TripventorySemanticColors.success
    val muted = scheme.onSurfaceVariant
    val maximum = counts?.maxOrNull()?.coerceAtLeast(1) ?: 1
    val interactive = onSelect != null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (interactive) interactiveMonthColumns(effectiveWidth) else spectrumColumns(effectiveWidth)
        Column(verticalArrangement = Arrangement.spacedBy(if (interactive && counts != null) 5.dp else 6.dp)) {
            (1..12).chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (interactive) 4.dp else 2.dp)) {
                    line.forEach { month ->
                        val verdict = verdicts?.get(month - 1)
                        val count = counts?.getOrElse(month - 1) { 0 }
                        val avoid = verdict == SeasonTimingVerdict.AVOID_WINDOW || verdict == SeasonTimingVerdict.MIXED_CAUTION
                        val recommended = verdict == SeasonTimingVerdict.PEAK_WINDOW
                        val unknown = verdicts != null && !avoid && !recommended
                        val isCalendar = counts != null
                        val isSelected = month == chosen
                        val isPeak = isCalendar && (count ?: 0) > 0 && count == maximum
                        val fraction = when {
                            count != null -> count.toFloat() / maximum
                            unknown -> 0f
                            avoid -> 0.64f
                            else -> 1f
                        }
                        val tint = when {
                            avoid -> caution
                            unknown || count == 0 -> muted.copy(alpha = 0.55f)
                            isSelected && isCalendar -> brand
                            isPeak -> gold
                            else -> success
                        }
                        val name = strings.shortMonthName(month)
                        val detail = verdict?.let { strings.text(seasonLabel(it)) } ?: strings.integer((count ?: 0).toLong())
                        val nowLabel = if (month == currentMonth) ", ${strings.text(UiTextExperience.CURRENT_MONTH)}" else ""
                        val description = "$name, $detail$nowLabel"
                        val content: @Composable () -> Unit = {
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = if (interactive) 4.dp else 0.dp, vertical = 4.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                count?.let {
                                    Text(
                                        strings.integer(it.toLong()),
                                        Modifier.testTag("experience-calendar-count-$month"),
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected || isPeak) FontWeight.Bold else FontWeight.SemiBold,
                                        color = when {
                                            isSelected -> scheme.onSurface
                                            isPeak -> gold
                                            it == 0 -> muted.copy(alpha = 0.55f)
                                            else -> success
                                        },
                                    )
                                }
                                Canvas(Modifier.fillMaxWidth().height(if (interactive && isCalendar) 26.dp else if (interactive) 26.dp else 40.dp)) {
                                    val baseline = size.height - 1.dp.toPx()
                                    val width = minOf(size.width * 0.72f, 26.dp.toPx())
                                    val x = (size.width - width) / 2f
                                    val h = if (unknown) 3.dp.toPx() else fraction * (baseline - 1.dp.toPx())
                                    val top = baseline - h
                                    if (!interactive) {
                                        drawLine(muted.copy(alpha = 0.14f), Offset(0f, baseline * 0.5f), Offset(size.width, baseline * 0.5f), 0.8.dp.toPx())
                                    }
                                    drawLine(muted.copy(alpha = if (isSelected && isCalendar) 0.36f else 0.24f), Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
                                    if (h > 0f && width > 0f) {
                                        val radius = CornerRadius(minOf(h / 2, 4.dp.toPx()))
                                        val barBase = when {
                                            isCalendar && !isSelected && isPeak -> success
                                            else -> tint
                                        }
                                        val intensity = if (isCalendar && !isSelected && !isPeak) 0.42f + 0.58f * fraction else 1f
                                        if (!unknown && (recommended || avoid || (count ?: 0) > 0)) {
                                            val halo = if (isSelected && isCalendar) 3.dp.toPx() else 2.dp.toPx()
                                            val haloAlpha = if (isSelected && isCalendar) 0.26f else 0.14f * intensity
                                            drawRoundRect(
                                                barBase.copy(alpha = haloAlpha),
                                                Offset((x - halo).coerceAtLeast(0f), (top - halo).coerceAtLeast(0f)),
                                                Size((width + 2 * halo).coerceAtMost(size.width), baseline - (top - halo).coerceAtLeast(0f)),
                                                CornerRadius(5.dp.toPx()),
                                            )
                                        }
                                        val light = when {
                                            unknown -> barBase
                                            isCalendar && !isSelected && isPeak -> lerp(gold, Color.White, 0.30f)
                                            else -> lerp(barBase, Color.White, 0.32f * intensity)
                                        }
                                        val mid = barBase.copy(alpha = intensity)
                                        val bottom = barBase.copy(alpha = 0.44f * intensity)
                                        drawRoundRect(
                                            Brush.verticalGradient(listOf(light, mid, bottom), top, baseline),
                                            Offset(x, top),
                                            Size(width, h),
                                            radius,
                                        )
                                        if (isCalendar && !isSelected && isPeak && h > 4.dp.toPx()) {
                                            drawLine(
                                                lerp(gold, Color.White, 0.4f),
                                                Offset(x + 2.dp.toPx(), top + 1.5.dp.toPx()),
                                                Offset(x + width - 2.dp.toPx(), top + 1.5.dp.toPx()),
                                                1.8.dp.toPx(),
                                                cap = StrokeCap.Round,
                                            )
                                        }
                                        if (avoid) clipRect(x, top, x + width, baseline) {
                                            var at = top
                                            while (at < baseline + width) {
                                                drawLine(caution, Offset(x, at), Offset(x + width, at - width), 1.5.dp.toPx())
                                                at += 6.dp.toPx()
                                            }
                                        }
                                    }
                                }
                                Text(
                                    if (!interactive && columns == 12 && effectiveWidth < 440f) name.take(1).uppercase() else name,
                                    textAlign = TextAlign.Center,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (isSelected || month == currentMonth || isPeak) FontWeight.Bold else FontWeight.Normal,
                                    color = if (isSelected) scheme.onSurface else muted,
                                )
                                if (currentMonth != null) {
                                    Box(Modifier.size(4.dp).background(if (month == currentMonth) brand else Color.Transparent, CircleShape))
                                }
                            }
                        }
                        if (onSelect != null) {
                            val tileBg = when {
                                isSelected && isCalendar -> lerp(scheme.surfaceContainerHigh, brand, 0.20f)
                                isSelected -> scheme.primaryContainer
                                isPeak -> lerp(scheme.surfaceContainer, gold, 0.06f)
                                else -> scheme.surfaceContainer
                            }
                            val tileBorder = when {
                                isSelected -> androidx.compose.foundation.BorderStroke(1.5.dp, brand)
                                isPeak -> androidx.compose.foundation.BorderStroke(0.8.dp, gold.copy(alpha = 0.35f))
                                isCalendar -> androidx.compose.foundation.BorderStroke(0.75.dp, scheme.outlineVariant.copy(alpha = 0.22f))
                                else -> null
                            }
                            Surface(
                                selected = isSelected,
                                onClick = { onSelect(month) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    .semantics { contentDescription = description }.testTag("experience-month-$month"),
                                color = tileBg,
                                shape = RoundedCornerShape(12.dp),
                                border = tileBorder,
                                content = content,
                            )
                        } else {
                            Box(Modifier.weight(1f).semantics { contentDescription = description }.testTag("experience-season-month-$month")) { content() }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExperienceCalendarMonthChart(
    counts: List<Int>,
    selected: Int,
    currentMonth: Int? = null,
    headerAction: (@Composable () -> Unit)? = null,
    onSelect: (Int) -> Unit,
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val brand = scheme.primary
    val success = TripventorySemanticColors.success
    val gold = TripventorySemanticColors.achievement
    val maximum = counts.maxOrNull()?.coerceAtLeast(1) ?: 1

    Column(Modifier.fillMaxWidth().testTag("experience-calendar-month-chart"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(StatIcons.CalendarMonth, null, Modifier.size(16.dp), tint = brand)
                Text(
                    strings.text(UiTextExperience.CALENDAR_COUNTS),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            headerAction?.invoke()
        }
        if (counts.size == 12 && counts.any { it > 0 }) {
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val padX = 8.dp.toPx()
                val usableW = (size.width - 2f * padX).coerceAtLeast(1f)
                val baseY = size.height - 3.dp.toPx()
                val topY = 5.dp.toPx()
                val amp = (baseY - topY).coerceAtLeast(1f)
                val points = counts.mapIndexed { idx, value ->
                    val x = padX + usableW * (idx / 11f)
                    val y = baseY - (value.toFloat() / maximum) * amp
                    Offset(x, y)
                }
                val wavePath = Path().apply {
                    moveTo(points.first().x, points.first().y)
                    for (i in 0 until points.lastIndex) {
                        val p0 = points[i]
                        val p1 = points[i + 1]
                        val cx = (p0.x + p1.x) / 2f
                        cubicTo(cx, p0.y, cx, p1.y, p1.x, p1.y)
                    }
                }
                val areaPath = Path().apply {
                    addPath(wavePath)
                    lineTo(points.last().x, baseY)
                    lineTo(points.first().x, baseY)
                    close()
                }
                drawLine(scheme.outlineVariant.copy(alpha = 0.28f), Offset(padX, baseY), Offset(padX + usableW, baseY), 1.dp.toPx())
                drawPath(
                    areaPath,
                    Brush.verticalGradient(
                        listOf(success.copy(alpha = 0.24f), brand.copy(alpha = 0.08f), Color.Transparent),
                        startY = topY,
                        endY = baseY,
                    ),
                )
                drawPath(
                    wavePath,
                    success.copy(alpha = 0.22f),
                    style = Stroke(5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                drawPath(
                    wavePath,
                    Brush.horizontalGradient(listOf(success.copy(alpha = 0.72f), gold, success, brand.copy(alpha = 0.85f))),
                    style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round),
                )
                // Gold crest sparks on the year's peak month(s).
                counts.forEachIndexed { idx, value ->
                    if (value == maximum && value > 0 && idx + 1 != selected) {
                        val pt = points[idx]
                        drawCircle(gold.copy(alpha = 0.32f), 5.dp.toPx(), pt)
                        drawCircle(lerp(gold, Color.White, 0.35f), 2.2.dp.toPx(), pt)
                    }
                }
                // Luminous beacon for the selected month.
                val selIdx = (selected - 1).coerceIn(0, 11)
                val selPt = points[selIdx]
                drawLine(brand.copy(alpha = 0.50f), selPt, Offset(selPt.x, baseY), 1.2.dp.toPx())
                drawCircle(
                    Brush.radialGradient(listOf(brand.copy(alpha = 0.52f), Color.Transparent), center = selPt, radius = 9.dp.toPx()),
                    radius = 9.dp.toPx(),
                    center = selPt,
                )
                drawCircle(brand, 4.dp.toPx(), selPt, style = Stroke(1.5.dp.toPx()))
                drawCircle(lerp(brand, scheme.onSurface, 0.65f), 1.9.dp.toPx(), selPt)
            }
        }
        MonthSpectrum(null, counts, selected, null, onSelect)
    }
}

internal fun phaseIndex(timing: VisitTimeOfDay): Int? = when (timing) {
    VisitTimeOfDay.DAWN -> 0
    VisitTimeOfDay.MORNING -> 1
    VisitTimeOfDay.MIDDAY -> 2
    VisitTimeOfDay.AFTERNOON -> 3
    VisitTimeOfDay.GOLDEN_HOUR -> 4
    VisitTimeOfDay.NIGHT -> 5
    VisitTimeOfDay.OPENING, VisitTimeOfDay.ANY -> null
}

internal fun formatLocalMinutes(minutes: Long): String =
    "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

@Composable
internal fun ExperienceDisclosure(
    title: String, icon: ImageVector, expanded: Boolean, tag: String, summary: String? = null, onToggle: () -> Unit,
) {
    val state = LocalUiStrings.current.text(if (expanded) UiTextExperience.EXPANDED else UiTextExperience.COLLAPSED)
    val focus = LocalFocusManager.current
    val tint = MaterialTheme.colorScheme.primary
    Surface(
        onClick = { focus.clearFocus(force = true); onToggle() },
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics { stateDescription = state },
        shape = RoundedCornerShape(14.dp),
        color = if (expanded) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent,
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            if (summary != null && !expanded && LocalDensity.current.fontScale < 1.5f) {
                Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                    Text(summary, Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelSmall)
                }
            }
            Icon(if (expanded) ExperienceGlyphs.ChevronUp else ExperienceGlyphs.ChevronDown, null, Modifier.size(16.dp))
        }
    }
}

@Composable
internal fun ExperienceScorePair(score: SightScore, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Column(modifier.fillMaxWidth().testTag("sight-score-reality-split"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf(
            Triple(UiTextExperience.SCORE_INTRINSIC, score.displayedIntrinsicTenths, MaterialTheme.colorScheme.onSurfaceVariant),
            Triple(UiTextExperience.SCORE_REALISTIC, score.displayedRealisticTenths, MaterialTheme.colorScheme.primary),
        ).forEach { (key, tenths, tint) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(key), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(strings.decimal(tenths / 10.0, 1), color = tint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"))
            }
            Surface(Modifier.fillMaxWidth().height(8.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = RoundedCornerShape(6.dp)) {
                Box {
                    Surface(Modifier.fillMaxWidth((tenths / 100f).coerceIn(0f, 1f)).height(8.dp), color = tint, shape = RoundedCornerShape(6.dp)) {}
                }
            }
        }
    }
}

/** Compact vector icon families; every catalogue code resolves even without a place-specific asset. */
internal object ExperienceGlyphs {
    private fun glyph(name: String, data: String): ImageVector =
        ImageVector.Builder("Tripventory.Experience.$name", 24.dp, 24.dp, 24f, 24f)
            .addPath(pathData = addPathNodes(data), fill = SolidColor(Color.Black)).build()

    val ChevronRight = glyph("Right", "M9 6L15 12L9 18L7.6 16.6L12.2 12L7.6 7.4Z")
    val ChevronDown = glyph("Down", "M6 9L12 15L18 9L16.6 7.6L12 12.2L7.4 7.6Z")
    val ChevronUp = glyph("Up", "M6 15L12 9L18 15L16.6 16.4L12 11.8L7.4 16.4Z")
    val Sun = glyph("Sun", "M11 1H13V5H11ZM11 19H13V23H11ZM1 11H5V13H1ZM19 11H23V13H19ZM3.5 4.9L4.9 3.5L7.7 6.3L6.3 7.7ZM16.3 17.7L17.7 16.3L20.5 19.1L19.1 20.5ZM3.5 19.1L6.3 16.3L7.7 17.7L4.9 20.5ZM16.3 6.3L19.1 3.5L20.5 4.9L17.7 7.7ZM12 7A5 5 0 1 1 12 17A5 5 0 1 1 12 7Z")
    val Camera = glyph("Camera", "M4 5H8L10 3H14L16 5H20Q22 5 22 7V19Q22 21 20 21H4Q2 21 2 19V7Q2 5 4 5ZM12 8A5 5 0 1 0 12 18A5 5 0 1 0 12 8ZM12 10A3 3 0 1 1 12 16A3 3 0 1 1 12 10Z")
    val Ticket = glyph("Ticket", "M2 5H22V10A2 2 0 0 0 22 14V19H2V14A2 2 0 0 0 2 10ZM10 7V9H12V7ZM10 11V13H12V11ZM10 15V17H12V15Z")
    val Lock = glyph("Lock", "M6 10V7A6 6 0 0 1 18 7V10H20V22H4V10ZM8 10H16V7A4 4 0 0 0 8 7ZM11 13V18H13V13Z")
    val Cloud = glyph("Cloud", "M7 18A5 5 0 0 1 6 8A7 7 0 0 1 19 10A4 4 0 0 1 18 18Z")
    val Steps = glyph("Steps", "M2 17H8V11H14V5H22V22H2Z")
    val Water = glyph("Water", "M12 2C8 8 5 11 5 15A7 7 0 0 0 19 15C19 11 16 8 12 2Z")
    val Currency = glyph("Currency", "M11 2H13V5H17V7H10A2 2 0 0 0 10 11H14A4 4 0 0 1 14 19H13V22H11V19H7V17H14A2 2 0 0 0 14 13H10A4 4 0 0 1 10 5H11Z")

    fun factor(code: ExperienceFactorCode): ImageVector {
        val name = code.name.split('_')
        return when {
            listOf("PHOTO", "VIDEO", "FILM", "DRONE", "TRIPOD", "FLASH", "GEAR", "EQUIPMENT").any { it in name } -> Camera
            code == ExperienceFactorCode.QUIET_HOUR_WINDOW -> StatIcons.Timer
            code == ExperienceFactorCode.ADMISSION_CHARGE_WINDOW || code == ExperienceFactorCode.FREE_ENTRY -> Currency
            listOf("PRICE", "COST", "VALUE", "FEE", "PRICING", "PAID").any { it in name } -> Currency
            listOf("CROWD", "GROUP", "GUIDE", "PRIVACY", "QUEUE", "SOLICITATION", "TOUTS").any { it in name } -> StatIcons.Groups
            listOf("BOOKING", "RESERVATION", "RESERVATIONS", "ENTRY", "TICKET", "CLOSURE", "OPENING").any { it in name } -> Ticket
            listOf("CLOUD", "FOG", "RAIN", "WIND", "WEATHER", "STORM", "COLD").any { it in name } -> Cloud
            listOf("WATER", "TIDE", "WAVE").any { it in name } -> Water
            listOf("TRANSPORT", "RAIL", "SHUTTLE", "ROAD", "PARKING", "CAR", "TRANSFER").any { it in name } -> StatIcons.Train
            listOf("STAIRS", "WALK", "CLIMB", "ELEVATION", "PHYSICAL", "ALTITUDE").any { it in name } -> Steps
            listOf("LIGHT", "HEAT", "SHADE", "SEASON", "BLOOM", "SNOW").any { it in name } -> Sun
            listOf("AUDIOGUIDE", "AUDIO", "INTERPRETATION", "LANGUAGE", "LANGUAGES").any { it in name } -> StatIcons.Info
            "TIME" in name -> StatIcons.Timer
            else -> when (code.category) {
                ExperienceFactorCategory.BOOKING_AND_VALUE -> Ticket
                ExperienceFactorCategory.FREEDOM_AND_RULES -> Lock
                ExperienceFactorCategory.CONDITIONS_AND_NATURE -> StatIcons.Landscape
                ExperienceFactorCategory.ACCESS_AND_EFFORT -> StatIcons.Navigation
                ExperienceFactorCategory.SETTING_AND_SAFETY -> StatIcons.Shield
            }
        }
    }
}

/** Approximate USD admission bracket shown as a compact scannable marker. */
internal enum class AdmissionPriceTier(val label: String) {
    FREE("$0"),
    UNDER_10("<$10"),
    TEN_TO_30("$10–30"),
    OVER_30("$30+"),
}

internal data class ResolvedPriceTier(
    val tier: AdmissionPriceTier,
    val minUsd: Double,
    val maxUsd: Double,
    val exactLabel: String,
)

/** Formats an exact USD amount cleanly (`$0`, `$26`, `$19.50`). */
internal fun formatUsdAmount(amount: Double, strings: UiStrings): String {
    val rounded = amount.roundToLong()
    val number = if (abs(amount - rounded) < 0.005) strings.integer(rounded) else strings.decimal(amount, 2)
    return "$$number"
}

private fun classifyUsdTier(maxUsd: Double): AdmissionPriceTier = when {
    maxUsd <= 0.0 -> AdmissionPriceTier.FREE
    maxUsd < 10.0 -> AdmissionPriceTier.UNDER_10
    maxUsd <= 30.0 -> AdmissionPriceTier.TEN_TO_30
    else -> AdmissionPriceTier.OVER_30
}

/**
 * Maps an exact USD price smoothly onto the 4 equal-width visual barometer segments
 * (`$0`, `<$10`, `$10–30`, `$30+`).
 */
internal fun usdScaleFraction(usd: Double): Float = when {
    usd <= 0.0 -> 0.125f
    usd < 10.0 -> 0.25f + (usd / 10.0).toFloat() * 0.25f
    usd <= 30.0 -> 0.50f + ((usd - 10.0) / 20.0).toFloat() * 0.25f
    else -> 0.75f + (((usd - 30.0) / 70.0).coerceIn(0.05, 0.92)).toFloat() * 0.25f
}

/**
 * Reads an attraction's verified exact USD admission facts into a visual barometer model.
 * Uses fresh canonical facts first; falls back to aggregating fresh variant admission facts.
 * Returns null for missing or non-USD prices rather than fabricating conversions.
 */
internal fun resolveAdmissionPriceTier(guide: ExperienceGuideDto, strings: UiStrings): ResolvedPriceTier? {
    fun resolveFromFactors(factors: List<ExperienceFactorDto>): ResolvedPriceTier? {
        val active = factors.filterNot { it.stale }
        val prices = active.filter {
            it.code == ExperienceFactorCode.ADMISSION_PRICE &&
                it.factState != FactorFactState.ABSENT &&
                it.factState != FactorFactState.NOT_APPLICABLE &&
                it.measurement?.unit == ExperienceMeasureUnit.CURRENCY_MINOR
        }.mapNotNull { it.measurement }
        if (prices.isEmpty()) {
            val isFree = active.any {
                it.code == ExperienceFactorCode.FREE_ENTRY && it.factState == FactorFactState.PRESENT
            }
            return if (isFree) {
                ResolvedPriceTier(AdmissionPriceTier.FREE, 0.0, 0.0, formatUsdAmount(0.0, strings))
            } else {
                null
            }
        }
        var minUsd = Double.MAX_VALUE
        var maxUsd = -1.0
        for (m in prices) {
            if (m.currency != "USD") return null
            val scale = m.currencyScale ?: 0
            val divisor = (1..scale).fold(1.0) { acc, _ -> acc * 10.0 }
            val lo = m.minimum / divisor
            val hi = m.maximum / divisor
            if (lo < minUsd) minUsd = lo
            if (hi > maxUsd) maxUsd = hi
        }
        if (maxUsd < 0.0 || minUsd == Double.MAX_VALUE) return null
        val loText = formatUsdAmount(minUsd, strings)
        val hiText = formatUsdAmount(maxUsd, strings)
        val exactLabel = if (loText == hiText) hiText else "$loText–$hiText"
        return ResolvedPriceTier(classifyUsdTier(maxUsd), minUsd, maxUsd, exactLabel)
    }

    return resolveFromFactors(guide.freshFactors())
        ?: resolveFromFactors(guide.variants.flatMap { it.factors })
}


/** Render verified normalized USD admission facts with a responsive four-tier position scale. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PriceTierTelemetryTile(resolved: ResolvedPriceTier, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val accent = when (resolved.tier) {
        AdmissionPriceTier.FREE, AdmissionPriceTier.UNDER_10 -> TripventorySemanticColors.success
        AdmissionPriceTier.TEN_TO_30 -> MaterialTheme.colorScheme.primary
        AdmissionPriceTier.OVER_30 -> TripventorySemanticColors.warning
    }
    val light = lerp(accent, Color.White, .46f)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val title = strings.text(UiTextExperience.factorKey(ExperienceFactorCode.ADMISSION_PRICE))
    Surface(
        modifier.fillMaxWidth().semantics { contentDescription = "$title: ${resolved.exactLabel}" }
            .testTag("place-experience-price-tier"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(ExperienceGlyphs.Currency, null, Modifier.size(18.dp), tint = accent)
                    Text(title, style = MaterialTheme.typography.labelLarge)
                }
                Text(resolved.exactLabel, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
            Canvas(Modifier.fillMaxWidth().height(22.dp)) {
                val gap = 4.dp.toPx()
                val height = 7.dp.toPx()
                val top = (size.height - height) / 2f
                val inset = 7.dp.toPx()
                val usable = (size.width - 2 * inset).coerceAtLeast(0f)
                val segmentWidth = ((usable - 3 * gap) / 4f).coerceAtLeast(0f)
                repeat(4) { index ->
                    val left = inset + index * (segmentWidth + gap)
                    val active = index in classifyUsdTier(resolved.minUsd).ordinal..resolved.tier.ordinal
                    if (active && segmentWidth > 0f) {
                        drawRoundRect(accent.copy(alpha = .22f), Offset(left - 1.dp.toPx(), top - 3.dp.toPx()),
                            Size(segmentWidth + 2.dp.toPx(), height + 6.dp.toPx()), CornerRadius(height))
                        drawRoundRect(Brush.horizontalGradient(listOf(accent, light), left, left + segmentWidth),
                            Offset(left, top), Size(segmentWidth, height), CornerRadius(height / 2f))
                    } else {
                        drawRoundRect(track, Offset(left, top), Size(segmentWidth, height), CornerRadius(height / 2f))
                    }
                }
                fun position(usd: Double): Float {
                    val tier = classifyUsdTier(usd).ordinal
                    val within = (usdScaleFraction(usd) * 4f - tier).coerceIn(0f, 1f)
                    return inset + tier * (segmentWidth + gap) + within * segmentWidth
                }
                val startX = position(resolved.minUsd)
                val endX = position(resolved.maxUsd)
                val centerY = size.height / 2f
                val bright = Color.White.copy(alpha = .90f)
                if (endX > startX) drawLine(bright, Offset(startX, centerY), Offset(endX, centerY), 2.dp.toPx(), StrokeCap.Round)
                for (x in listOf(startX, endX).distinct()) {
                    drawCircle(accent.copy(alpha = .24f), 6.5.dp.toPx(), Offset(x, centerY))
                    drawCircle(accent, 4.5.dp.toPx(), Offset(x, centerY))
                    drawCircle(bright, 2.2.dp.toPx(), Offset(x, centerY))
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                if (maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 208f) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        AdmissionPriceTier.entries.forEach { tier ->
                            Text(
                                tier.label, Modifier.weight(1f), textAlign = TextAlign.Center,
                                color = if (tier == resolved.tier) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                } else {
                    Text(resolved.tier.label, style = MaterialTheme.typography.labelMedium, color = accent)
                }
            }
        }
    }
}

/** Whole-hour scale covers the actual range, including visits longer than six hours. */
internal fun durationScaleMaximum(maxMinutes: Int): Long = maxOf(360L, ((maxMinutes.toLong() + 119L) / 120L) * 120L)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PersonalFitGaugeCard(
    personalTenths: Int,
    baselineScore: SightScore?,
    weights: List<Int>,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val delta = baselineScore?.let { personalTenths - it.displayedTenths(null) }
    val accents = listOf(
        Color(0xFFE5B65F),
        Color(0xFFB29BE5),
        Color(0xFF82AFDD),
        Color(0xFFDE91B6),
        Color(0xFF75C9AF),
    )
    Surface(
        modifier.fillMaxWidth().testTag("experience-personal-fit-gauge"),
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val compactGauge = LocalDensity.current.fontScale <= 1.3f
                val value = strings.decimal(personalTenths / 10.0, 1)
                val accessibleScore = strings.text(UiTextExperience.PERSONAL_SCORE, value)
                if (compactGauge) Box(
                    Modifier.size(72.dp).clearAndSetSemantics { contentDescription = accessibleScore },
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.size(72.dp)) {
                        val stroke = 6.dp.toPx()
                        val inset = 8.dp.toPx()
                        val arcSize = Size(size.width - 2 * inset, size.height - 2 * inset)
                        val sweep = 240f * (personalTenths / 100f).coerceIn(0f, 1f)
                        drawArc(track, 150f, 240f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        if (sweep > 0f) {
                            drawArc(primary.copy(alpha = .22f), 150f, sweep, false, Offset(inset, inset), arcSize,
                                style = Stroke(12.dp.toPx(), cap = StrokeCap.Round))
                            drawArc(Brush.horizontalGradient(listOf(primary, lerp(primary, Color.White, .45f))), 150f, sweep,
                                false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("/10", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(if (compactGauge) strings.text(UiTextExperience.PERSONAL_FIT) else accessibleScore,
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (delta != null && delta != 0) {
                        val sign = if (delta > 0) "+" else "–"
                        Text("${strings.text(UiTextWorld.SIGHT_SCORE_TITLE)} ${baselineScore?.display(strings)} · $sign${strings.decimal(abs(delta) / 10.0, 1)}",
                            color = if (delta > 0) TripventorySemanticColors.success else TripventorySemanticColors.warning,
                            style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
            Canvas(Modifier.fillMaxWidth().height(8.dp)) {
                val active = weights.count { it > 0 }
                val total = weights.sum().coerceAtLeast(1).toFloat()
                val gap = 2.dp.toPx()
                var cursor = 0f
                weights.forEachIndexed { index, weight ->
                    if (weight > 0) {
                        val width = (weight / total * (size.width - gap * (active - 1))).coerceAtLeast(0f)
                        drawRoundRect(accents[index % accents.size], Offset(cursor, 0f), Size(width, size.height),
                            CornerRadius(4.dp.toPx()))
                        cursor += width + gap
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SightScoreDimension.entries.forEachIndexed { index, dimension ->
                    val percentage = weights.getOrElse(index) { 0 }
                    if (percentage > 0) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Box(Modifier.size(7.dp).background(accents[index], CircleShape))
                            Text("${strings.text(dimension.labelKey())} $percentage%", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}
