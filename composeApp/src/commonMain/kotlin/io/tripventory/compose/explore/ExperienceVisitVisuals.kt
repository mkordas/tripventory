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
    Column(
        Modifier.fillMaxWidth().testTag(if (onSelect == null) "experience-season-chart" else "experience-optimizer-season-chart"),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(strings.text(UiTextExperience.SEASON_CHART), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!guide.stale && guide.bestMonths.isNotEmpty()) {
                RangeLabel(strings.text(UiTextExperience.BEST_MONTHS), formatMonthRanges(guide.bestMonths, strings), brand)
            }
            if (!guide.stale && guide.avoidMonths.isNotEmpty()) {
                RangeLabel(strings.text(UiTextExperience.AVOID_MONTHS), formatMonthRanges(guide.avoidMonths, strings), caution)
            }
        }
        MonthSpectrum(months, null, selected, currentMonth, onSelect)
        if (months.any { it == SeasonTimingVerdict.UNKNOWN }) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(12.dp, 3.dp).background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f), RoundedCornerShape(2.dp)))
                Text(strings.text(UiTextExperience.SEASON_UNRATED), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RangeLabel(label: String, value: String, tint: Color) {
    Surface(shape = RoundedCornerShape(50), color = tint.copy(alpha = 0.1f)) {
        Text("$label  $value", Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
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
    val brand = MaterialTheme.colorScheme.primary
    val caution = TripventorySemanticColors.warning
    val success = TripventorySemanticColors.success
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val maximum = counts?.maxOrNull()?.coerceAtLeast(1) ?: 1
    val interactive = onSelect != null
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = if (interactive) interactiveMonthColumns(effectiveWidth) else spectrumColumns(effectiveWidth)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..12).chunked(columns).forEach { line ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (interactive) 4.dp else 2.dp)) {
                    line.forEach { month ->
                        val verdict = verdicts?.get(month - 1)
                        val count = counts?.getOrElse(month - 1) { 0 }
                        val avoid = verdict == SeasonTimingVerdict.AVOID_WINDOW || verdict == SeasonTimingVerdict.MIXED_CAUTION
                        val recommended = verdict == SeasonTimingVerdict.PEAK_WINDOW
                        val unknown = verdicts != null && !avoid && !recommended
                        val fraction = if (count != null) count.toFloat() / maximum else if (unknown) 0f else 1f
                        val tint = when {
                            avoid -> caution
                            unknown || count == 0 -> muted.copy(alpha = 0.55f)
                            chosen == month && count != null -> brand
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
                                    Text(strings.integer(it.toLong()), Modifier.testTag("experience-calendar-count-$month"),
                                        style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold,
                                        color = if (month == chosen) MaterialTheme.colorScheme.onPrimaryContainer else tint)
                                }
                                Canvas(Modifier.fillMaxWidth().height(if (interactive && counts != null) 32.dp else if (interactive) 14.dp else 40.dp)) {
                                    val baseline = size.height - 1.dp.toPx()
                                    val width = minOf(size.width * 0.72f, 26.dp.toPx())
                                    val x = (size.width - width) / 2f
                                    val h = if (unknown) 3.dp.toPx() else fraction * (baseline - 1.dp.toPx())
                                    val top = baseline - h
                                    drawLine(muted.copy(alpha = 0.24f), Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
                                    if (h > 0f && width > 0f) {
                                        drawRoundRect(Brush.verticalGradient(listOf(tint, tint.copy(alpha = 0.45f)), top, baseline),
                                            Offset(x, top), Size(width, h), CornerRadius(minOf(h / 2, 4.dp.toPx())))
                                        if (avoid) clipRect(x, top, x + width, baseline) {
                                            var at = top
                                            while (at < baseline + width) {
                                                drawLine(caution, Offset(x, at), Offset(x + width, at - width), 1.5.dp.toPx())
                                                at += 6.dp.toPx()
                                            }
                                        }
                                    }
                                }
                                Text(if (!interactive && columns == 12 && effectiveWidth < 440f) name.take(1).uppercase() else name,
                                    textAlign = TextAlign.Center, style = MaterialTheme.typography.labelSmall,
                                    fontWeight = if (month == chosen || month == currentMonth) FontWeight.Bold else FontWeight.Normal,
                                    color = if (month == chosen) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant)
                                if (currentMonth != null) {
                                    Box(Modifier.size(4.dp).background(if (month == currentMonth) brand else Color.Transparent, CircleShape))
                                }
                            }
                        }
                        if (onSelect != null) {
                            Surface(selected = month == chosen, onClick = { onSelect(month) },
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                                    .semantics { contentDescription = description }.testTag("experience-month-$month"),
                                color = if (month == chosen) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                                shape = RoundedCornerShape(12.dp),
                                border = if (month == chosen) androidx.compose.foundation.BorderStroke(1.dp, brand) else null,
                                content = content)
                        } else {
                            Box(Modifier.weight(1f).semantics { contentDescription = description }.testTag("experience-season-month-$month")) { content() }
                        }
                    }
                }
            }
        }
    }
    if (currentMonth != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(4.dp).background(brand, CircleShape))
            Text(strings.text(UiTextExperience.CURRENT_MONTH), style = MaterialTheme.typography.labelSmall, color = muted)
        }
    }
}

@Composable
internal fun ExperienceCalendarMonthChart(counts: List<Int>, selected: Int, currentMonth: Int? = null, onSelect: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("experience-calendar-month-chart"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextExperience.CALENDAR_COUNTS), style = MaterialTheme.typography.titleSmall)
        MonthSpectrum(null, counts, selected, currentMonth, onSelect)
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

@Composable
internal fun ExperienceDaypartChart(timing: VisitTimeOfDay) {
    val strings = LocalUiStrings.current
    val phase = phaseIndex(timing)
    val tone = MaterialTheme.colorScheme.primary
    val horizon = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth().testTag("experience-daypart-chart"), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(strings.text(UiTextExperience.DAYPART_CHART), style = MaterialTheme.typography.labelMedium, color = horizon)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(if (phase == null) StatIcons.Timer else ExperienceGlyphs.Sun, null, Modifier.size(18.dp), tint = tone)
            Text(strings.text(UiTextExperience.timeOfDayKey(timing)), style = MaterialTheme.typography.titleLarge,
                color = tone, fontWeight = FontWeight.SemiBold)
        }
        // An event such as opening has no known position on the solar arc.
        if (phase != null) Canvas(Modifier.fillMaxWidth().height(80.dp).testTag("experience-solar-arc")) {
            val inset = 12.dp.toPx()
            val baseline = size.height * 0.78f
            fun point(t: Float): Offset {
                val altitude = if (t <= 4f) kotlin.math.sin(t * kotlin.math.PI / 4).toFloat() else -(t - 4f) * 0.22f
                return Offset(inset + (size.width - 2 * inset) * t / 5f, baseline - altitude * size.height * 0.6f)
            }
            val sky = Path().apply {
                moveTo(point(0f).x, baseline)
                for (i in 1..64) point(i / 16f).let { lineTo(it.x, it.y) }
                close()
            }
            drawPath(sky, Brush.verticalGradient(listOf(tone.copy(alpha = 0.32f), Color.Transparent)))
            drawLine(horizon.copy(alpha = 0.35f), Offset(0f, baseline), Offset(size.width, baseline), 1.dp.toPx())
            for (i in 0 until 80) {
                val active = kotlin.math.abs((i + 0.5f) / 16 - phase) <= 0.48f
                drawLine(if (active) tone else horizon.copy(alpha = 0.55f), point(i / 16f), point((i + 1) / 16f),
                    if (active) 3.dp.toPx() else 1.dp.toPx())
            }
            for (i in 0..5) {
                val node = point(i.toFloat())
                if (i == phase) drawCircle(tone.copy(alpha = 0.22f), 11.dp.toPx(), node)
                drawCircle(if (i == phase) tone else horizon, if (i == phase) 5.dp.toPx() else 2.dp.toPx(), node)
            }
        }
    }
}

internal fun formatLocalMinutes(minutes: Long): String =
    "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

/** Source-backed local clock intervals, shown on the actual 24-hour scale rather than invented curves. */
@Composable
internal fun ExperienceHourWindowChart(factors: List<ExperienceFactorDto>) {
    val windows = factors.filter {
        !it.stale && it.factState == FactorFactState.PRESENT &&
            it.measurement?.unit == ExperienceMeasureUnit.LOCAL_MINUTE_OF_DAY
    }
    if (windows.isEmpty()) return
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("experience-hour-windows"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        windows.forEach { factor ->
            val interval = factor.measurement ?: return@forEach
            val tone = MaterialTheme.colorScheme.primary
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            val night = MaterialTheme.colorScheme.surfaceContainerHighest
            Text(strings.text(UiTextExperience.factorKey(factor.code)), style = MaterialTheme.typography.labelLarge)
            Text("${formatLocalMinutes(interval.minimum)}–${formatLocalMinutes(interval.maximum)}",
                style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), color = tone)
            Canvas(Modifier.fillMaxWidth().height(28.dp)) {
                val y = size.height / 2
                val band = Brush.horizontalGradient(listOf(night, tone.copy(alpha = 0.42f), muted.copy(alpha = 0.65f), tone.copy(alpha = 0.42f), night))
                drawRoundRect(band, Offset(0f, y - 5.dp.toPx()), Size(size.width, 10.dp.toPx()), CornerRadius(5.dp.toPx()))
                for (hour in 0..24) {
                    val x = size.width * hour / 24
                    val half = if (hour % 6 == 0) 9.dp.toPx() else 2.dp.toPx()
                    drawLine(muted, Offset(x, y - half), Offset(x, y + half), 1.dp.toPx())
                }
                val start = size.width * interval.minimum / 1440f
                val end = size.width * interval.maximum / 1440f
                drawLine(tone, Offset(start, y), Offset(end, y), 14.dp.toPx())
                for (x in listOf(start, end)) drawLine(tone, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf("00", "06", "12", "18", "24").forEach {
                    Text(it, style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"), color = muted)
                }
            }
        }
    }
}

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
    val accent = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val title = strings.text(UiTextExperience.factorKey(ExperienceFactorCode.ADMISSION_PRICE))
    Surface(
        modifier.fillMaxWidth().semantics { contentDescription = "$title: ${resolved.exactLabel}" }
            .testTag("place-experience-price-tier"),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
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
            Canvas(Modifier.fillMaxWidth().height(18.dp)) {
                val gap = 4.dp.toPx()
                val height = 7.dp.toPx()
                val top = (size.height - height) / 2f
                val inset = 4.dp.toPx()
                val usable = (size.width - 2 * inset).coerceAtLeast(0f)
                val segmentWidth = ((usable - 3 * gap) / 4f).coerceAtLeast(0f)
                repeat(4) { index ->
                    drawRoundRect(
                        if (index in classifyUsdTier(resolved.minUsd).ordinal..resolved.tier.ordinal) accent.copy(alpha = .7f) else track,
                        Offset(inset + index * (segmentWidth + gap), top), Size(segmentWidth, height),
                        CornerRadius(height / 2f),
                    )
                }
                val startX = inset + usdScaleFraction(resolved.minUsd) * usable
                val endX = inset + usdScaleFraction(resolved.maxUsd) * usable
                val centerY = size.height / 2f
                drawLine(accent, Offset(startX, centerY), Offset(endX, centerY), 3.dp.toPx(), StrokeCap.Round)
                drawCircle(accent, radius = 4.dp.toPx(), center = Offset(startX, centerY))
                drawCircle(accent, radius = 4.dp.toPx(), center = Offset(endX, centerY))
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

@Composable
internal fun DurationTelemetryTile(duration: io.tripventory.shared.api.DurationRangeDto) {
    val strings = LocalUiStrings.current
    val primary = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val maximum = durationScaleMaximum(duration.maxMinutes)
    Surface(Modifier.fillMaxWidth().testTag("place-experience-timing"), shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(StatIcons.Timer, null, Modifier.size(16.dp), tint = primary)
                Text(strings.text(UiTextExperience.DURATION), style = MaterialTheme.typography.labelMedium, color = muted, modifier = Modifier.weight(1f))
                Text(formatDurationRange(duration, strings), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            }
            Canvas(Modifier.fillMaxWidth().height(20.dp)) {
                val inset = 4.dp.toPx()
                val width = (size.width - 2 * inset).coerceAtLeast(0f)
                val center = size.height / 2
                val height = 6.dp.toPx()
                drawRoundRect(track, Offset(inset, center - height / 2), Size(width, height), CornerRadius(height / 2))
                for (tick in 0..6) {
                    val x = inset + width * tick / 6f
                    drawLine(muted.copy(alpha = .45f), Offset(x, center + height / 2), Offset(x, center + height), 1.dp.toPx())
                }
                val start = inset + width * (duration.minMinutes / maximum.toFloat()).coerceIn(0f, 1f)
                val end = inset + width * (duration.maxMinutes / maximum.toFloat()).coerceIn(0f, 1f)
                drawLine(primary, Offset(start, center), Offset(end, center), height)
                for (x in listOf(start, end).distinct()) drawCircle(primary, 3.dp.toPx(), Offset(x, center))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                listOf(0L, maximum / 120, maximum / 60).forEach { hour ->
                    Text(strings.text(UiTextExperience.DURATION_HOURS, hour.toInt()), style = MaterialTheme.typography.labelSmall, color = muted)
                }
            }
        }
    }
}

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
    val accents = listOf(primary, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.secondary,
        TripventorySemanticColors.success, TripventorySemanticColors.achievement)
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
                        val stroke = 7.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, 150f, 240f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        drawArc(primary, 150f, 240f * (personalTenths / 100f).coerceIn(0f, 1f),
                            false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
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
