package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiTextExperience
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

@Composable
private fun seasonTint(verdict: SeasonTimingVerdict): Color = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> TripventorySemanticColors.success
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> TripventorySemanticColors.warning
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun seasonMarker(verdict: SeasonTimingVerdict): String = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> "+"
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> "!"
    else -> "–"
}

private fun seasonLabel(verdict: SeasonTimingVerdict): String = when (verdict) {
    SeasonTimingVerdict.PEAK_WINDOW -> UiTextExperience.BEST_MONTHS
    SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.MIXED_CAUTION -> UiTextExperience.AVOID_MONTHS
    else -> UiTextExperience.SEASON_UNRATED
}

/** Responsive twelve-month qualitative chart. Unclassified months explicitly remain unassessed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ExperienceSeasonChart(guide: ExperienceGuideDto, selected: Int? = null, onSelect: ((Int) -> Unit)? = null) {
    val strings = LocalUiStrings.current
    val months = seasonChartMonths(guide)
    if (months.all { it == SeasonTimingVerdict.UNKNOWN } && onSelect == null) return
    Surface(
        modifier = Modifier.fillMaxWidth().testTag(if (onSelect == null) "experience-season-chart" else "experience-optimizer-season-chart"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(StatIcons.CalendarMonth, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(strings.text(UiTextExperience.SEASON_CHART), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Three or four columns on narrow screens, six/tablet and twelve on desktop.
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = when {
                    effectiveWidth >= 768f -> 12
                    effectiveWidth >= 390f -> 6
                    effectiveWidth >= 280f -> 4
                    effectiveWidth >= 180f -> 3
                    else -> 2
                }
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    (1..12).chunked(columns).forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            line.forEach { month ->
                                val verdict = months[month - 1]
                                val tint = seasonTint(verdict)
                                val highlighted = selected == month
                                val monthName = strings.shortMonthName(month)
                                val description = "$monthName: ${strings.text(seasonLabel(verdict))}"
                                val shape = RoundedCornerShape(9.dp)
                                val tile = Modifier.weight(1f).heightIn(min = 48.dp)
                                    .semantics { contentDescription = description }
                                    .testTag(if (onSelect == null) "experience-season-month-$month" else "experience-month-$month")
                                val bg = if (verdict == SeasonTimingVerdict.UNKNOWN) MaterialTheme.colorScheme.surfaceContainerHighest else tint.copy(alpha = 0.19f)
                                val border = BorderStroke(if (highlighted) 2.dp else 1.dp, if (highlighted) MaterialTheme.colorScheme.primary else tint.copy(alpha = 0.3f))
                                val content: @Composable () -> Unit = {
                                    Column(Modifier.padding(horizontal = 3.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text(seasonMarker(verdict), color = tint, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                        Text(monthName, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                                    }
                                }
                                if (onSelect == null) Surface(modifier = tile, shape = shape, color = bg, border = border, content = content)
                                else Surface(selected = highlighted, onClick = { onSelect(month) }, modifier = tile, shape = shape, color = bg, border = border, content = content)
                            }
                        }
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                listOf(SeasonTimingVerdict.PEAK_WINDOW, SeasonTimingVerdict.AVOID_WINDOW, SeasonTimingVerdict.UNKNOWN).forEach { verdict ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(seasonMarker(verdict), color = seasonTint(verdict), fontWeight = FontWeight.Bold)
                        Text(strings.text(seasonLabel(verdict)), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

/**
 * A daypart rail highlights only the verified recommendation. Opening and ANY are relative
 * recommendations, not fixed hours; other positions are intentionally unscored.
 */
@Composable
internal fun ExperienceDaypartChart(timing: VisitTimeOfDay) {
    val strings = LocalUiStrings.current
    val dayparts = listOf(VisitTimeOfDay.DAWN, VisitTimeOfDay.MORNING, VisitTimeOfDay.MIDDAY, VisitTimeOfDay.AFTERNOON, VisitTimeOfDay.GOLDEN_HOUR, VisitTimeOfDay.NIGHT)
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("experience-daypart-chart"),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(StatIcons.Timer, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(strings.text(UiTextExperience.DAYPART_CHART), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            val recommended = strings.text(UiTextExperience.timeOfDayKey(timing))
            Text(recommended, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            if (timing in dayparts) {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val columns = if (maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 540f) 6 else if (maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f) >= 220f) 3 else 2
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        dayparts.chunked(columns).forEach { line ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                line.forEach { part ->
                                    val chosen = part == timing
                                    val accent = if (chosen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Surface(
                                            Modifier.fillMaxWidth().height(5.dp),
                                            shape = RoundedCornerShape(4.dp),
                                            color = if (chosen) accent else MaterialTheme.colorScheme.outlineVariant,
                                        ) {}
                                        Icon(if (part == VisitTimeOfDay.NIGHT) StatIcons.DarkMode else ExperienceGlyphs.Sun, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                                        Text(strings.text(UiTextExperience.timeOfDayKey(part)), style = MaterialTheme.typography.labelSmall, color = accent, textAlign = TextAlign.Center, fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal)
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
    Surface(Modifier.fillMaxWidth().testTag("experience-hour-windows"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            windows.forEach { factor ->
                val interval = factor.measurement ?: return@forEach
                val tint = MaterialTheme.colorScheme.primary
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(strings.text(UiTextExperience.factorKey(factor.code)), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text("${formatLocalMinutes(interval.minimum)}–${formatLocalMinutes(interval.maximum)}", style = MaterialTheme.typography.titleLarge, color = tint, fontWeight = FontWeight.Bold)
                    Surface(Modifier.fillMaxWidth().height(9.dp), color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(5.dp)) {
                        Row {
                            if (interval.minimum > 0) Box(Modifier.weight(interval.minimum.toFloat()).height(9.dp))
                            if (interval.maximum > interval.minimum) Surface(Modifier.weight((interval.maximum - interval.minimum).toFloat()).height(9.dp), color = tint, shape = RoundedCornerShape(4.dp)) {}
                            if (interval.maximum < 1440) Box(Modifier.weight((1440 - interval.maximum).toFloat()).height(9.dp))
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        val labels = if (LocalDensity.current.fontScale > 1.4f) listOf("00:00", "12:00", "24:00") else listOf("00:00", "06:00", "12:00", "18:00", "24:00")
                        labels.forEach { label ->
                            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

/** Counts are derived from fresh canonical/variant season records, not predicted popularity. */
@Composable
internal fun ExperienceCalendarMonthChart(counts: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    val strings = LocalUiStrings.current
    val maximum = counts.maxOrNull()?.coerceAtLeast(1) ?: 1
    Surface(Modifier.fillMaxWidth().testTag("experience-calendar-month-chart"), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextExperience.CALENDAR_COUNTS), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val effectiveWidth = maxWidth.value / LocalDensity.current.fontScale.coerceAtLeast(1f)
                val columns = if (effectiveWidth >= 768f) 12 else if (effectiveWidth >= 390f) 6 else if (effectiveWidth >= 280f) 4 else if (effectiveWidth >= 180f) 3 else 2
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..12).chunked(columns).forEach { line ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            line.forEach { month ->
                                val count = counts.getOrElse(month - 1) { 0 }
                                val chosen = selected == month
                                val tint = if (chosen) MaterialTheme.colorScheme.primary else TripventorySemanticColors.success
                                Surface(
                                    selected = chosen, onClick = { onSelect(month) },
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("experience-month-$month"),
                                    shape = RoundedCornerShape(8.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(if (chosen) 2.dp else 1.dp, if (chosen) tint else MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Column(Modifier.padding(horizontal = 4.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(strings.integer(count.toLong()), style = MaterialTheme.typography.labelLarge, color = tint, fontWeight = FontWeight.Bold)
                                        Surface(Modifier.fillMaxWidth().height(4.dp), color = MaterialTheme.colorScheme.outlineVariant, shape = RoundedCornerShape(3.dp)) {
                                            Box { if (count > 0) Surface(Modifier.fillMaxWidth(count.toFloat() / maximum).height(4.dp), color = tint, shape = RoundedCornerShape(3.dp)) {} }
                                        }
                                        Text(strings.shortMonthName(month), style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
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

/** Shared disclosure with a generous target and persistent visual/semantic expansion state. */
@Composable
internal fun ExperienceDisclosure(title: String, icon: ImageVector, expanded: Boolean, tag: String, onToggle: () -> Unit) {
    val expansionState = LocalUiStrings.current.text(if (expanded) UiTextExperience.EXPANDED else UiTextExperience.COLLAPSED)
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics {
            stateDescription = expansionState
        },
        shape = RoundedCornerShape(12.dp),
        color = if (expanded) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Icon(if (expanded) ExperienceGlyphs.ChevronUp else ExperienceGlyphs.ChevronDown, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
internal fun ExperienceScorePair(score: SightScore, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    Column(modifier.fillMaxWidth().testTag("sight-score-reality-split"), verticalArrangement = Arrangement.spacedBy(7.dp)) {
        listOf(
            Triple(UiTextExperience.SCORE_INTRINSIC, score.displayedIntrinsicTenths, TripventorySemanticColors.achievement),
            Triple(UiTextExperience.SCORE_REALISTIC, score.displayedRealisticTenths, TripventorySemanticColors.success),
        ).forEach { (key, tenths, tint) ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(key), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(strings.decimal(tenths / 10.0, 1), color = tint, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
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
        val name = code.name
        return when {
            listOf("PHOTO", "VIDEO", "FILM", "DRONE", "TRIPOD", "FLASH", "GEAR", "EQUIPMENT").any { name.contains(it) } -> Camera
            listOf("PRICE", "COST", "VALUE", "FEE", "PRICING", "PAID", "FREE_ENTRY").any { name.contains(it) } -> Currency
            listOf("CROWD", "GROUP", "GUIDE", "PRIVACY", "QUEUE", "SOLICITATION", "TOUTS").any { name.contains(it) } -> StatIcons.Groups
            listOf("BOOK", "RESERV", "ENTRY", "TICKET", "CLOSURE", "OPENING").any { name.contains(it) } -> Ticket
            listOf("CLOUD", "FOG", "RAIN", "WIND", "WEATHER", "STORM", "COLD").any { name.contains(it) } -> Cloud
            listOf("WATER", "TIDE", "WAVE").any { name.contains(it) } -> Water
            listOf("TRANSPORT", "RAIL", "SHUTTLE", "ROAD", "PARKING", "CAR_", "TRANSFER").any { name.contains(it) } -> StatIcons.Train
            listOf("STAIRS", "WALK", "CLIMB", "ELEVATION", "PHYSICAL", "ALTITUDE").any { name.contains(it) } -> Steps
            listOf("LIGHT", "HEAT", "SHADE", "SEASON", "BLOOM", "SNOW").any { name.contains(it) } -> Sun
            name.contains("TIME") -> StatIcons.Timer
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
