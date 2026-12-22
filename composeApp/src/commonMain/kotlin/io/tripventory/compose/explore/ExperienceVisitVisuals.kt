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
internal fun ExperienceSeasonChart(guide: ExperienceGuideDto, selected: Int? = null, onSelect: ((Int) -> Unit)? = null) {
    val strings = LocalUiStrings.current
    val months = seasonChartMonths(guide)
    if (months.all { it == SeasonTimingVerdict.UNKNOWN } && onSelect == null) return
    val brand = MaterialTheme.colorScheme.primary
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
        MonthSpectrum(months, null, selected, interactive = onSelect != null)
        if (onSelect != null) MonthSelector(selected, onSelect) { month ->
            strings.text(seasonLabel(months[month - 1]))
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

/** Equal height for each qualitative category. Only the discovery calendar supplies numeric counts. */
@Composable
private fun MonthSpectrum(verdicts: List<SeasonTimingVerdict>?, counts: List<Int>?, chosen: Int?, interactive: Boolean) {
    val strings = LocalUiStrings.current
    val brand = MaterialTheme.colorScheme.primary
    val caution = TripventorySemanticColors.warning
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val maximum = counts?.maxOrNull()?.coerceAtLeast(1) ?: 1
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = spectrumColumns(effectiveWidth)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (1..12).chunked(columns).forEach { line ->
                Canvas(Modifier.fillMaxWidth().height(if (columns == 12) 64.dp else 44.dp)) {
                    val cell = size.width / line.size
                    val bar = minOf(cell * 0.62f, 30.dp.toPx())
                    val base = size.height - 2.dp.toPx()
                    for (i in 0..3) {
                        val y = base * i / 3
                        drawLine(muted.copy(alpha = 0.13f), Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    }
                    line.forEachIndexed { index, month ->
                        val verdict = verdicts?.get(month - 1)
                        val avoid = verdict == SeasonTimingVerdict.AVOID_WINDOW || verdict == SeasonTimingVerdict.MIXED_CAUTION
                        val value = when {
                            counts != null -> counts.getOrElse(month - 1) { 0 }.toFloat() / maximum
                            verdict == SeasonTimingVerdict.PEAK_WINDOW -> 1f
                            avoid -> 0.52f
                            else -> 0f
                        }
                        val tone = when {
                            avoid -> caution
                            value == 0f -> muted.copy(alpha = 0.45f)
                            else -> brand
                        }
                        val x = cell * (index + 0.5f)
                        val h = if (counts == null) maxOf(3.dp.toPx(), value * (base - 6.dp.toPx())) else value * (base - 6.dp.toPx())
                        val y = base - h
                        val left = x - bar / 2
                        val radius = CornerRadius(minOf(h / 2, 4.dp.toPx()))
                        if (h > 0f) drawRoundRect(Brush.verticalGradient(listOf(tone, tone.copy(alpha = 0.45f)), y, base),
                            Offset(left, y), Size(bar, h), radius)
                        if (avoid) clipRect(left, y + 2.dp.toPx(), left + bar, base - 2.dp.toPx()) {
                            var at = y
                            while (at < base + bar) {
                                drawLine(caution, Offset(left, at), Offset(left + bar, at - bar), 1.5.dp.toPx())
                                at += 6.dp.toPx()
                            }
                        }
                        if (month == chosen) drawCircle(brand, 2.5.dp.toPx(), Offset(x, y - 3.dp.toPx()))
                    }
                }
                // At full width the interactive month row itself labels each pillar.
                if (!interactive || effectiveWidth < 672f) Row(Modifier.fillMaxWidth()) {
                    line.forEach { month ->
                        val name = strings.shortMonthName(month)
                        val detail = verdicts?.let { strings.text(seasonLabel(it[month - 1])) }
                            ?: strings.integer(counts.orEmpty().getOrElse(month - 1) { 0 }.toLong())
                        Text(if (effectiveWidth < 440f) name.take(1).uppercase() else name,
                            modifier = Modifier.weight(1f).semantics { contentDescription = "$name, $detail" }.testTag("experience-season-month-$month"),
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (month == chosen) brand else muted)
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthSelector(chosen: Int?, onSelect: (Int) -> Unit, detail: (Int) -> String) {
    val strings = LocalUiStrings.current
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
        val columns = when {
            effectiveWidth >= 672f -> 12
            effectiveWidth >= 288f -> 6
            effectiveWidth >= 208f -> 4
            effectiveWidth >= 150f -> 3
            else -> 2
        }
        Column {
            (1..12).chunked(columns).forEach { line ->
                Row {
                    line.forEach { month ->
                        val name = strings.shortMonthName(month)
                        val description = "$name, ${detail(month)}"
                        ChoicePill(name, chosen == month, "experience-month-$month",
                            Modifier.weight(1f).semantics { contentDescription = description }, segmented = true) {
                            onSelect(month)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ExperienceCalendarMonthChart(counts: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    Column(Modifier.fillMaxWidth().testTag("experience-calendar-month-chart"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(strings.text(UiTextExperience.CALENDAR_COUNTS), style = MaterialTheme.typography.titleSmall)
        MonthSpectrum(null, counts, selected, interactive = true)
        MonthSelector(selected, onSelect) { strings.integer(counts.getOrElse(it - 1) { 0 }.toLong()) }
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
                val segmentWidth = ((size.width - 3 * gap) / 4f).coerceAtLeast(0f)
                repeat(4) { index ->
                    drawRoundRect(
                        if (index in classifyUsdTier(resolved.minUsd).ordinal..resolved.tier.ordinal) accent.copy(alpha = .7f) else track,
                        Offset(index * (segmentWidth + gap), top), Size(segmentWidth, height),
                        CornerRadius(height / 2f),
                    )
                }
                val startX = usdScaleFraction(resolved.minUsd) * size.width
                val endX = usdScaleFraction(resolved.maxUsd) * size.width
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
                Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(72.dp)) {
                        val stroke = 7.dp.toPx()
                        val inset = stroke / 2f
                        val arcSize = Size(size.width - stroke, size.height - stroke)
                        drawArc(track, 150f, 240f, false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                        drawArc(primary, 150f, 240f * (personalTenths / 100f).coerceIn(0f, 1f),
                            false, Offset(inset, inset), arcSize, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(strings.text(UiTextExperience.PERSONAL_SCORE, strings.decimal(personalTenths / 10.0, 1)),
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
