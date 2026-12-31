package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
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
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 336.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        // Column headings stop growing at 130% text so that the longest one still fits its seventh of a narrow phone.
        val density = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.3f))) {
            Row(Modifier.fillMaxWidth().padding(bottom = 2.dp)) {
                WEEKDAY_KEYS.forEachIndexed { index, key ->
                    Text(
                        strings.text(key), Modifier.weight(1f), maxLines = 1, softWrap = false, textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant.copy(alpha = if (index >= 5) 0.6f else 1f),
                    )
                }
            }
        }
        // Seven columns cannot each reserve 48 dp on a phone; cells keep a 40 dp tall target that fills the whole column.
        CompositionLocalProvider(LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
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
                                Box(Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.Center) {
                                    DayNumber(
                                        "${date.dayOfMonth}", style = MaterialTheme.typography.bodyMedium,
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

/** Day numbers grow up to 160% text: beyond that two digits no longer fit a seventh of a narrow phone and would break apart. */
@Composable
private fun DayNumber(text: String, style: TextStyle, fontWeight: FontWeight) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(1.6f))) {
        Text(text, style = style, fontWeight = fontWeight, maxLines = 1, softWrap = false)
    }
}
