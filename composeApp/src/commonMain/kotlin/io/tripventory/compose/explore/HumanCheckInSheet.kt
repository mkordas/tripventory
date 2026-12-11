package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.StatIcons
import io.tripventory.compose.UiTextEntity
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates
import kotlinx.datetime.LocalDate

/**
 * *Mark visited* sheet for lazy users: confirming at once saves "some time in the past" (undated, Tier E, nothing invented).
 * Optionally refine it step by step with tap-only pickers: Today, or a year, then a month, then a day, then a last day for a longer stay.
 * It previews what the check-in also collects (cascade, Tier B, never written as rows) and, for a transboundary place,
 * lets the user tick every country side they visited; each ticked side becomes its own visit with that explicit side.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HumanCheckInSheet(
    entity: EntityDetailDto,
    today: LocalDate,
    busy: Boolean,
    failedMessage: String?,
    onDismiss: () -> Unit,
    onConfirm: (dates: CheckInDates, countryIds: List<String>) -> Unit
) {
    val strings = LocalUiStrings.current
    var pick by remember { mutableStateOf(WhenPick()) }
    var sides by remember { mutableStateOf(setOf<String>()) }
    var showEarlier by remember { mutableStateOf(false) }
    var decade by remember { mutableStateOf<Int?>(null) }
    var endOffset by remember { mutableStateOf(0) }
    var invalid by remember { mutableStateOf(false) }
    val needsSide = entity.countrySides.size > 1
    val newParents = entity.cascade.filter { !it.alreadyCollected }
    val recent = recentYears(today)
    val pickedYear = pick.year
    val earlierOpen = showEarlier || (pickedYear != null && pickedYear < recent.last())

    fun submit() {
        val resolved = CheckInDates.resolve(pick.toCheckInWhen(), today)
        if (resolved == null || (needsSide && sides.isEmpty())) { invalid = resolved == null; return }
        invalid = false
        onConfirm(resolved, entity.countrySides.map { it.id }.filter { it in sides })
    }

    // Rendered in the page, not in a Dialog: a separate dialog root made Compose Web throw
    // 'layouts are not part of the same hierarchy' when focus returned to the page after saving.
    Card(Modifier.fillMaxWidth().testTag("checkin-sheet")) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(strings.text(UiTextEntity.CHECKIN_TITLE, entity.name), style = MaterialTheme.typography.titleMedium)
            Text(strings.text(UiTextEntity.CHECKIN_WHEN), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                pickSummary(pick, strings.text(UiTextEntity.CHECKIN_TODAY), strings.text(UiTextEntity.CHECKIN_UNDATED), strings::shortMonthName),
                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("checkin-summary")
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = pick.today, onClick = { pick = pick.pickToday(); invalid = false },
                    label = { Text(strings.text(UiTextEntity.CHECKIN_TODAY)) }, modifier = Modifier.testTag("checkin-today")
                )
            }

            Hint(strings.text(UiTextEntity.CHECKIN_YEAR_HINT))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                recent.forEach { year ->
                    FilterChip(
                        selected = pick.year == year, onClick = { pick = pick.pickYear(year); endOffset = 0; invalid = false },
                        label = { Text("$year") }, modifier = Modifier.testTag("checkin-year-$year")
                    )
                }
                FilterChip(
                    selected = earlierOpen, onClick = { showEarlier = !earlierOpen },
                    label = { Text(strings.text(UiTextEntity.CHECKIN_EARLIER)) }, modifier = Modifier.testTag("checkin-earlier")
                )
            }
            if (earlierOpen) {
                val activeDecade = decade ?: pickedYear?.let { it / 10 * 10 }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    earlierDecades(today).forEach { start ->
                        FilterChip(
                            selected = activeDecade == start, onClick = { decade = start },
                            label = { Text(strings.text(UiTextEntity.CHECKIN_DECADE, start)) }, modifier = Modifier.testTag("checkin-decade-$start")
                        )
                    }
                }
                if (activeDecade != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    yearsOfDecade(activeDecade, today).forEach { year ->
                        FilterChip(
                            selected = pick.year == year, onClick = { pick = pick.pickYear(year); endOffset = 0; invalid = false },
                            label = { Text("$year") }, modifier = Modifier.testTag("checkin-year-$year")
                        )
                    }
                }
            }

            val year = pick.year
            if (year != null) {
                Hint(strings.text(UiTextEntity.CHECKIN_MONTH_HINT))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (1..12).forEach { month ->
                        FilterChip(
                            selected = pick.month == month, enabled = month <= lastSelectableMonth(year, today),
                            onClick = { pick = pick.pickMonth(month); endOffset = 0; invalid = false },
                            label = { Text(strings.shortMonthName(month)) }, modifier = Modifier.testTag("checkin-month-$month")
                        )
                    }
                }
            }
            val month = pick.month
            if (year != null && month != null) {
                Hint(strings.text(UiTextEntity.CHECKIN_DAY_HINT))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    (1..daysInMonth(year, month)).forEach { day ->
                        FilterChip(
                            selected = pick.day == day, enabled = day <= lastSelectableDay(year, month, today),
                            onClick = { pick = pick.pickDay(day); endOffset = 0; invalid = false },
                            label = { Text("$day") }, modifier = Modifier.testTag("checkin-day-$day")
                        )
                    }
                }
            }
            val start = pick.start
            if (start != null) {
                val monthStart = endMonthStart(start, endOffset)
                val days = endDays(start, endOffset, today)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Hint(strings.text(UiTextEntity.CHECKIN_END_HINT), Modifier.weight(1f, fill = false))
                    if (endOffset > 0) TextButton(onClick = { endOffset-- }, modifier = Modifier.testTag("checkin-end-prev")) { Text(strings.text(UiTextEntity.CHECKIN_PREV_MONTH)) }
                    if (canShowNextEndMonth(start, endOffset, today)) TextButton(onClick = { endOffset++ }, modifier = Modifier.testTag("checkin-end-next")) { Text(strings.text(UiTextEntity.CHECKIN_NEXT_MONTH)) }
                }
                if (endOffset > 0) Text("${strings.shortMonthName(monthStart.monthNumber)} ${monthStart.year}", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    days.forEach { date ->
                        FilterChip(
                            selected = pick.endDay == date, onClick = { pick = pick.pickEnd(date); invalid = false },
                            label = { Text("${date.dayOfMonth}") }, modifier = Modifier.testTag("checkin-end-${date}")
                        )
                    }
                }
            }

            if (needsSide) {
                Text(strings.text(UiTextEntity.CHECKIN_SIDE_TITLE), style = MaterialTheme.typography.titleSmall)
                entity.countrySides.forEach { country ->
                    val checked = country.id in sides
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Checkbox) { sides = if (checked) sides - country.id else sides + country.id }
                            .testTag("checkin-side-${country.id}")
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Text(country.name, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
            if (newParents.isNotEmpty()) {
                Text(
                    strings.text(UiTextEntity.CHECKIN_ALSO_COLLECTS, newParents.joinToString(" · ") { it.name }),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp).testTag("checkin-cascade")
                )
            }
            if (invalid) Text(strings.text(UiTextEntity.CHECKIN_INVALID), color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-invalid"))
            failedMessage?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("checkin-failed")) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ActionPill(
                    text = strings.text(UiTextEntity.CHECKIN_CONFIRM), icon = StatIcons.Check, filled = true,
                    enabled = !busy && (!needsSide || sides.isNotEmpty()), onClick = ::submit, modifier = Modifier.testTag("checkin-confirm")
                )
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("checkin-cancel")) { Text(strings.text(UiTextEntity.CHECKIN_CANCEL)) }
            }
        }
    }
}

@Composable
private fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
