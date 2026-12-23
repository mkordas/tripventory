package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.EntityRefDto
import kotlinx.datetime.LocalDate

private enum class PickStep { YEAR, MONTH, DAY, END }

/**
 * Tap-only date picker, the one mandatory way to enter a date anywhere in the app (see `docs/architecture/PRODUCT_PRINCIPLES.md`).
 * Shared by the *Mark visited* sheet, the visit editor and (through `StepDateFields.kt`) every other date input. A row of four step tabs (Year, Month, Day,
 * Until) shows what is chosen; only the active step's choices are listed below, and picking a value moves on to the next step,
 * so it stays short. Optional **Today** sits above; [showEnd] = false drops the *Until* step for single-day inputs. No dialogs or pop-ups, so nothing can detach from the page while it is open.
 * [tagPrefix] namespaces the test tags (`<prefix>-year-2024`, `<prefix>-month-6`, `<prefix>-step-day`, ...).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WhenPicker(
    pick: WhenPick, onPickRaw: (WhenPick) -> Unit, today: LocalDate, tagPrefix: String, showToday: Boolean,
    showEnd: Boolean = true,
    showMonth: Boolean = true,
    showDay: Boolean = true,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    // Choosing a value replaces the chips that were just tapped; a node must not be removed while it still holds focus
    // (Compose Web throws 'layouts are not part of the same hierarchy'), so focus is released first.
    val onPick: (WhenPick) -> Unit = { next -> focus.clearFocus(force = true); onPickRaw(next) }
    // A complete exact date opens on its day grid when there is no *Until* step: the day is what people change most.
    var step by remember { mutableStateOf(if (!showEnd && pick.start != null) PickStep.DAY else PickStep.YEAR) }
    var showEarlier by remember { mutableStateOf(false) }
    var decade by remember { mutableStateOf<Int?>(null) }
    var endOffset by remember { mutableStateOf(pick.start?.let { endMonthOffsetOf(it, pick.endDay) } ?: 0) }
    val recent = recentYears(today)
    val pickedYear = pick.year
    val earlierOpen = showEarlier || (pickedYear != null && pickedYear < recent.last())
    val gap = Arrangement.spacedBy(8.dp)
    val year = pick.year
    val month = pick.month
    val start = pick.start

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (showToday) FilterChip(
            selected = pick.today, onClick = { onPick(pick.pickToday()) },
            label = { Text(strings.text(UiTextEntity.CHECKIN_TODAY)) }, modifier = Modifier.testTag("$tagPrefix-today")
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StepTab(
                strings.text(UiTextEntity.CHECKIN_STEP_YEAR), year?.toString(), step == PickStep.YEAR, true,
                Modifier.weight(1f).testTag("$tagPrefix-step-year")
            ) { focus.clearFocus(force = true); step = PickStep.YEAR }
            if (showMonth) StepTab(
                strings.text(UiTextEntity.CHECKIN_STEP_MONTH), month?.let { strings.shortMonthName(it) }, step == PickStep.MONTH, year != null,
                Modifier.weight(1f).testTag("$tagPrefix-step-month")
            ) { focus.clearFocus(force = true); step = PickStep.MONTH }
            if (showDay) StepTab(
                strings.text(UiTextEntity.CHECKIN_STEP_DAY), pick.day?.toString(), step == PickStep.DAY, month != null,
                Modifier.weight(1f).testTag("$tagPrefix-step-day")
            ) { focus.clearFocus(force = true); step = PickStep.DAY }
            if (showEnd) StepTab(
                strings.text(UiTextEntity.CHECKIN_STEP_END), pick.endDay?.dayOfMonth?.toString(), step == PickStep.END, start != null,
                Modifier.weight(1f).testTag("$tagPrefix-step-end")
            ) { focus.clearFocus(force = true); step = PickStep.END }
        }

        when {
            step == PickStep.YEAR || year == null -> {
                FlowRow(horizontalArrangement = gap, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    recent.forEach { y ->
                        FilterChip(
                            selected = pick.year == y,
                            onClick = { val next = pick.pickYear(y); onPick(next); endOffset = 0; if (next.year != null) step = PickStep.MONTH },
                            label = { Text("$y") }, modifier = Modifier.testTag("$tagPrefix-year-$y")
                        )
                    }
                    FilterChip(
                        selected = earlierOpen, onClick = { showEarlier = !earlierOpen },
                        label = { Text(strings.text(UiTextEntity.CHECKIN_EARLIER)) }, modifier = Modifier.testTag("$tagPrefix-earlier")
                    )
                }
                if (earlierOpen) {
                    val activeDecade = decade ?: pickedYear?.let { it / 10 * 10 }
                    FlowRow(horizontalArrangement = gap, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        earlierDecades(today).forEach { d ->
                            FilterChip(
                                selected = activeDecade == d, onClick = { decade = d },
                                label = { Text(strings.text(UiTextEntity.CHECKIN_DECADE, d)) }, modifier = Modifier.testTag("$tagPrefix-decade-$d")
                            )
                        }
                    }
                    if (activeDecade != null) FlowRow(horizontalArrangement = gap, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        yearsOfDecade(activeDecade, today).forEach { y ->
                            FilterChip(
                                selected = pick.year == y,
                                onClick = { val next = pick.pickYear(y); onPick(next); endOffset = 0; if (next.year != null) step = PickStep.MONTH },
                                label = { Text("$y") }, modifier = Modifier.testTag("$tagPrefix-year-$y")
                            )
                        }
                    }
                }
            }
            step == PickStep.MONTH || month == null -> FlowRow(horizontalArrangement = gap, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                (1..12).forEach { m ->
                    FilterChip(
                        selected = pick.month == m, enabled = m <= lastSelectableMonth(year, today),
                        onClick = { val next = pick.pickMonth(m); onPick(next); endOffset = 0; if (next.month != null) step = PickStep.DAY },
                        label = { Text(strings.shortMonthName(m)) }, modifier = Modifier.testTag("$tagPrefix-month-$m")
                    )
                }
            }
            step == PickStep.DAY || start == null -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                (1..daysInMonth(year, month)).forEach { d ->
                    FilterChip(
                        selected = pick.day == d, enabled = d <= lastSelectableDay(year, month, today),
                        onClick = { val next = pick.pickDay(d); onPick(next); endOffset = 0; if (showEnd && next.day != null) step = PickStep.END },
                        label = { Text("$d") }, modifier = Modifier.testTag("$tagPrefix-day-$d")
                    )
                }
            }
            else -> {
                val monthStart = endMonthStart(start, endOffset)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    PickerHint(strings.text(UiTextEntity.CHECKIN_END_HINT), Modifier.weight(1f))
                    if (endOffset > 0) TextButton(onClick = { endOffset-- }, modifier = Modifier.testTag("$tagPrefix-end-prev")) { Text(strings.text(UiTextEntity.CHECKIN_PREV_MONTH)) }
                    if (canShowNextEndMonth(start, endOffset, today)) TextButton(onClick = { endOffset++ }, modifier = Modifier.testTag("$tagPrefix-end-next")) { Text(strings.text(UiTextEntity.CHECKIN_NEXT_MONTH)) }
                }
                if (endOffset > 0) Text("${strings.shortMonthName(monthStart.monthNumber)} ${monthStart.year}", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    endDays(start, endOffset, today).forEach { date ->
                        FilterChip(
                            selected = pick.endDay == date, onClick = { onPick(pick.pickEnd(date)) },
                            label = { Text("${date.dayOfMonth}") }, modifier = Modifier.testTag("$tagPrefix-end-$date")
                        )
                    }
                }
            }
        }
    }
}

/** One step of the picker: a small label over the chosen value (or a dash). The active step is filled; a step is off until the one before it is chosen. */
@Composable
private fun StepTab(label: String, value: String?, active: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(14.dp),
        color = if (active) scheme.secondaryContainer else scheme.surface.copy(alpha = 0f),
        border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) scheme.primary else scheme.outlineVariant),
        modifier = modifier
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f))
            Text(
                value ?: "–", style = MaterialTheme.typography.titleSmall, fontWeight = if (value != null) FontWeight.SemiBold else FontWeight.Normal,
                color = if (value != null) scheme.onSurface else scheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.5f)
            )
        }
    }
}

/** One tick box per country side of a border sight; ticking several makes a multi-country visit. */
@Composable
internal fun CountrySideTicks(sides: List<EntityRefDto>, selected: Set<String>, onToggle: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        sides.forEach { country ->
            val checked = country.id in selected
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { onToggle(country.id) }.testTag("checkin-side-${country.id}")
            ) {
                Checkbox(checked = checked, onCheckedChange = null)
                Text(country.name, modifier = Modifier.padding(start = 8.dp))
            }
        }
    }
}

@Composable
internal fun PickerHint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
