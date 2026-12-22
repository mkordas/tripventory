package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextExperience
import io.tripventory.shared.api.ExperienceFactorCategory
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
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

/** Responsive twelve-month qualitative spectrum chart (delegates to [ExperienceSeasonSpectrum]). */
@Composable
internal fun ExperienceSeasonChart(
    guide: ExperienceGuideDto,
    selected: Int? = null,
    currentMonth: Int? = null,
    modifier: Modifier = Modifier,
    onSelect: ((Int) -> Unit)? = null,
) {
    ExperienceSeasonSpectrum(guide = guide, selected = selected, currentMonth = currentMonth, onSelect = onSelect, modifier = modifier)
}

/** Smooth diurnal horizon arc (delegates to [ExperienceDaypartArc]). */
@Composable
internal fun ExperienceDaypartChart(timing: VisitTimeOfDay) {
    ExperienceDaypartArc(timing = timing)
}

internal fun formatLocalMinutes(minutes: Long): String =
    "${(minutes / 60).toString().padStart(2, '0')}:${(minutes % 60).toString().padStart(2, '0')}"

/** Source-backed local clock intervals on a 24-hour ruler (delegates to [ExperienceHourRuler]). */
@Composable
internal fun ExperienceHourWindowChart(factors: List<ExperienceFactorDto>) {
    ExperienceHourRuler(factors = factors)
}

/** Vertical column histogram for verified seasonal counts (delegates to [ExperienceCalendarHistogram]). */
@Composable
internal fun ExperienceCalendarMonthChart(counts: List<Int>, selected: Int, onSelect: (Int) -> Unit) {
    ExperienceCalendarHistogram(counts = counts, selected = selected, onSelect = onSelect)
}

/** Cohesive borderless tonal drawer wrapping a `48 dp+` disclosure header and its expanded body. */
@Composable
internal fun ExperienceDrawer(
    title: String,
    icon: ImageVector,
    expanded: Boolean,
    tag: String,
    onToggle: () -> Unit,
    badge: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val expansionState = LocalUiStrings.current.text(if (expanded) UiTextExperience.EXPANDED else UiTextExperience.COLLAPSED)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = if (expanded) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.fillMaxWidth()) {
            Surface(
                onClick = onToggle,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics {
                    stateDescription = expansionState
                },
                shape = RoundedCornerShape(14.dp),
                color = if (expanded) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f) else Color.Transparent,
            ) {
                Row(
                    Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (!badge.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerHighest,
                        ) {
                            Text(
                                badge,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                            )
                        }
                    }
                    Icon(
                        if (expanded) ExperienceGlyphs.ChevronUp else ExperienceGlyphs.ChevronDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            if (expanded) {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    content = content,
                )
            }
        }
    }
}

/** Shared disclosure header retained for standalone toggles. */
@Composable
internal fun ExperienceDisclosure(title: String, icon: ImageVector, expanded: Boolean, tag: String, onToggle: () -> Unit) {
    val expansionState = LocalUiStrings.current.text(if (expanded) UiTextExperience.EXPANDED else UiTextExperience.COLLAPSED)
    Surface(
        onClick = onToggle,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics {
            stateDescription = expansionState
        },
        shape = RoundedCornerShape(14.dp),
        color = if (expanded) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f) else MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Icon(
                if (expanded) ExperienceGlyphs.ChevronUp else ExperienceGlyphs.ChevronDown,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** Dual radial arc gauges comparing Intrinsic appeal vs Visit reality. */
@Composable
internal fun ExperienceScorePair(score: SightScore, modifier: Modifier = Modifier) {
    ExperienceScoreGauges(score = score, modifier = modifier)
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
        val tokens = code.name.split('_').toSet()
        return when {
            listOf("PHOTO", "PHOTOGRAPHY", "VIDEO", "FILM", "FILMING", "DRONE", "TRIPOD", "FLASH", "GEAR", "EQUIPMENT").any { it in tokens } -> Camera
            listOf("PRICE", "COST", "VALUE", "FEE", "FEES", "PRICING", "PAID", "CHARGE").any { it in tokens } ||
                ("FREE" in tokens && "ENTRY" in tokens) -> Currency
            "HOUR" in tokens || "HOURS" in tokens || "TIME" in tokens -> StatIcons.Timer
            listOf("CROWD", "CROWDS", "GROUP", "GUIDE", "PRIVACY", "QUEUE", "SOLICITATION", "TOUTS").any { it in tokens } -> StatIcons.Groups
            listOf("BOOK", "BOOKING", "RESERV", "RESERVATION", "ENTRY", "TICKET", "TICKETS", "CLOSURE", "OPENING").any { it in tokens } -> Ticket
            listOf("CLOUD", "FOG", "RAIN", "WIND", "WEATHER", "STORM", "COLD").any { it in tokens } -> Cloud
            listOf("WATER", "TIDE", "WAVE").any { it in tokens } -> Water
            listOf("TRANSPORT", "RAIL", "SHUTTLE", "ROAD", "PARKING", "CAR", "TRANSFER").any { it in tokens } -> StatIcons.Train
            listOf("STAIRS", "WALK", "CLIMB", "ELEVATION", "PHYSICAL", "ALTITUDE").any { it in tokens } -> Steps
            listOf("LIGHT", "LIGHTING", "HEAT", "SHADE", "SEASON", "SEASONAL", "BLOOM", "SNOW").any { it in tokens } -> Sun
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
