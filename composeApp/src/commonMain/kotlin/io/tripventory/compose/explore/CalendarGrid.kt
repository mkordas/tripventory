package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import kotlinx.datetime.LocalDate
import kotlinx.datetime.isoDayNumber

private val WEEKDAY_KEYS = listOf(
    UiTextWorld.WEEKDAY_MON, UiTextWorld.WEEKDAY_TUE, UiTextWorld.WEEKDAY_WED, UiTextWorld.WEEKDAY_THU,
    UiTextWorld.WEEKDAY_FRI, UiTextWorld.WEEKDAY_SAT, UiTextWorld.WEEKDAY_SUN,
)

/** Monday-first weeks of one month; `null` pads the cells before the 1st and after the last day. */
internal fun calendarWeeks(year: Int, month: Int): List<List<LocalDate?>> {
    val leading = LocalDate(year, month, 1).dayOfWeek.isoDayNumber - 1
    val cells = List<LocalDate?>(leading) { null } + (1..daysInMonth(year, month)).map { LocalDate(year, month, it) }
    return cells.chunked(7).map { week -> week + List(7 - week.size) { null } }
}

/**
 * One month as a compact Monday-to-Sunday calendar. [rangeStart]..[selected] is tinted when choosing the last day of a stay.
 * The width is capped so the month stays a calendar, not a stretched table, on wide screens.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CalendarGrid(
    year: Int,
    month: Int,
    today: LocalDate,
    selected: LocalDate?,
    enabled: (LocalDate) -> Boolean,
    tag: (LocalDate) -> String,
    onPick: (LocalDate) -> Unit,
    rangeStart: LocalDate? = null,
    gridTag: String? = null,
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val headings = WEEKDAY_KEYS.map { strings.text(it) }
    val headingWidth = headings.maxOf { heading ->
        measurer.measure(AnnotatedString(heading), MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false).size.width
    }
    val dayWidth = measurer.measure(
        AnnotatedString("88"), MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
        maxLines = 1, softWrap = false,
    ).size.width
    val minCell = maxOf(44.dp, with(density) { maxOf(headingWidth, dayWidth).toDp() } + 8.dp)
    BoxWithConstraints(Modifier.widthIn(max = 380.dp).fillMaxWidth().then(gridTag?.let { Modifier.testTag(it) } ?: Modifier)) {
        // Large accessibility text is never shrunk. Scroll the aligned week if a narrow screen
        // cannot accommodate all seven full-size controls, instead of clipping the day or its hit target.
        val gridWidth = maxOf(maxWidth, minCell * 7 + 12.dp)
        Column(Modifier.horizontalScroll(rememberScrollState()).width(gridWidth), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                headings.forEachIndexed { index, heading ->
                    Text(
                        heading, Modifier.weight(1f), maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant.copy(alpha = if (index >= 5) 0.8f else 1f),
                    )
                }
            }
            CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides 44.dp) {
                calendarWeeks(year, month).forEach { week ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                        week.forEach { date ->
                            if (date == null) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                val isSelected = date == selected || date == rangeStart
                                val inRange = rangeStart != null && selected != null && date > rangeStart && date < selected
                                val selectable = enabled(date)
                                Surface(
                                    selected = isSelected,
                                    onClick = { onPick(date) },
                                    enabled = selectable,
                                    shape = RoundedCornerShape(12.dp),
                                    color = when {
                                        isSelected -> scheme.primary
                                        inRange -> scheme.primaryContainer
                                        else -> Color.Transparent
                                    },
                                    contentColor = when {
                                        isSelected -> scheme.onPrimary
                                        inRange -> scheme.onPrimaryContainer
                                        !selectable -> scheme.onSurface.copy(alpha = 0.3f)
                                        date == today -> scheme.primary
                                        else -> scheme.onSurface
                                    },
                                    border = if (date == today && !isSelected) BorderStroke(1.dp, scheme.primary) else null,
                                    modifier = Modifier.weight(1f).semantics { role = Role.Checkbox }.testTag(tag(date)),
                                ) {
                                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
                                        Text(
                                            "${date.dayOfMonth}", style = MaterialTheme.typography.bodyMedium, maxLines = 1, softWrap = false,
                                            fontWeight = if (isSelected || date == today) FontWeight.Bold else FontWeight.Medium,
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
}
