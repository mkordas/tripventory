package io.tripventory.compose

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WhenPicker
import io.tripventory.compose.explore.parseIsoDate
import io.tripventory.compose.explore.pickSummary
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlin.time.Clock

/*
 * MANDATORY DATE INPUT (docs/architecture/PRODUCT_PRINCIPLES.md, "Date input standard"): every date in the app is entered with the
 * tap-only Year > Month > Day (> Until) step picker from `explore/WhenPicker.kt`. No typed dates, no Material DatePicker, no dialog or
 * pop-up. The fields below wrap it for the three kinds of date a form needs:
 *  - [StepDateField]       one exact day (flight date, airport visit, observation date);
 *  - [StepDateRangeField]  an exact first day and an optional last day (road trips);
 *  - [StepWhenField]       a flexible "when" - year, month, day or a range - with "some time in the past" as the lazy default.
 * Each shows a one-line header that expands in place. Picking a day (or the last step) collapses it again.
 */

@Composable
internal fun rememberToday(): LocalDate = remember { Clock.System.todayIn(TimeZone.currentSystemDefault()) }

/** Flights can be planned ahead, so their pickers reach a few years into the future; everything else stops at today. */
internal fun latestSelectable(today: LocalDate, allowFuture: Boolean): LocalDate = if (allowFuture) LocalDate(today.year + 3, 12, 31) else today

private fun exactPick(value: String): WhenPick = parseIsoDate(value)?.let { WhenPick(year = it.year, month = it.monthNumber, day = it.dayOfMonth) } ?: WhenPick()

private fun rangePick(from: String, to: String): WhenPick {
    val start = parseIsoDate(from) ?: return WhenPick()
    val end = parseIsoDate(to)?.takeIf { it > start }
    return WhenPick(year = start.year, month = start.monthNumber, day = start.dayOfMonth, endDay = end)
}

@Composable
private fun StepDateHeader(
    label: String, summary: String?, tag: String, open: Boolean, modifier: Modifier,
    enabled: Boolean = true, compact: Boolean = false, singleDay: Boolean = false, onToggle: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val calendar = if (singleDay) StatIcons.CalendarMonth else Icons.Default.DateRange
    if (compact) {
        Surface(
            onClick = onToggle, enabled = enabled, shape = RoundedCornerShape(12.dp),
            color = if (open) scheme.secondaryContainer else scheme.surfaceContainerHigh,
            modifier = modifier.fillMaxWidth().testTag(tag)
        ) {
            Row(
                Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(calendar, contentDescription = null, modifier = Modifier.size(18.dp), tint = scheme.primary)
                Text(summary ?: label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Text(if (open) "▴" else "▾", color = scheme.onSurfaceVariant)
            }
        }
        return
    }
    Surface(
        onClick = onToggle, enabled = enabled, shape = RoundedCornerShape(12.dp), color = scheme.surface.copy(alpha = 0f),
        border = BorderStroke(if (open) 1.5.dp else 1.dp, if (open) scheme.primary else scheme.outline),
        modifier = modifier.fillMaxWidth().testTag(tag)
    ) {
        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(label, Modifier.fillMaxWidth(), style = if (summary == null) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelSmall, color = if (open) scheme.primary else scheme.onSurfaceVariant)
                if (summary != null) Text(summary, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
            Icon(calendar, contentDescription = null, tint = if (open) scheme.primary else scheme.onSurfaceVariant)
        }
    }
}

/** One exact day as an ISO string (`yyyy-MM-dd`, blank = not set). [tag] is the header's test tag; chips are `<tag>-year-2027`, `<tag>-month-6`, `<tag>-day-15`. */
@Composable
internal fun StepDateField(
    value: String, onValueChange: (String) -> Unit, label: String, tag: String, modifier: Modifier = Modifier,
    allowFuture: Boolean = false, optional: Boolean = true, compact: Boolean = false,
    todayOverride: LocalDate? = null, enabled: Boolean = true, showToday: Boolean = true
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val fallbackToday = rememberToday()
    val today = todayOverride ?: fallbackToday
    var open by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(exactPick(value)) }
    // Follow outside changes (a form reset, another screen filling the field) without discarding a half-made pick.
    LaunchedEffect(value) { if (value != pick.start?.toString().orEmpty()) pick = exactPick(value) }
    fun collapse() { focus.clearFocus(force = true); open = false }
    LaunchedEffect(enabled) { if (!enabled && open) collapse() }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepDateHeader(label, value.takeIf { it.isNotBlank() }?.let(strings::date), tag, open && enabled, Modifier,
            compact = compact, enabled = enabled, singleDay = true) { focus.clearFocus(force = true); open = !open }
        if (open && enabled) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (showToday) FilterChip(
                    selected = value == today.toString(),
                    onClick = { focus.clearFocus(force = true); pick = exactPick(today.toString()); onValueChange(today.toString()); open = false },
                    label = { Text(strings.text(UiTextEntity.CHECKIN_TODAY)) }, modifier = Modifier.testTag("$tag-today")
                )
                if (optional && value.isNotBlank()) TextButton(
                    onClick = { focus.clearFocus(force = true); pick = WhenPick(); onValueChange("") }, modifier = Modifier.testTag("$tag-clear")
                ) { Text(strings.text(UiText.UNKNOWN_DATE)) }
            }
            WhenPicker(
                pick, { next ->
                    pick = next
                    val day = next.start
                    if (day != null) { onValueChange(day.toString()); open = false } else if (value.isNotBlank()) onValueChange("")
                },
                latestSelectable(today, allowFuture), tag, showToday = false, showEnd = false
            )
        }
    }
}

/** An exact first day and an optional later last day (both ISO, blank = not set), reported together through [onChange]. */
@Composable
internal fun StepDateRangeField(
    from: String, to: String, onChange: (from: String, to: String) -> Unit, label: String, tag: String, modifier: Modifier = Modifier,
    allowFuture: Boolean = false, onOpen: () -> Unit = {}
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val today = rememberToday()
    var open by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(rangePick(from, to)) }
    fun fromOf(p: WhenPick) = p.start?.toString().orEmpty()
    fun toOf(p: WhenPick) = p.endDay?.toString().orEmpty()
    LaunchedEffect(from, to) { if (from != fromOf(pick) || to != toOf(pick)) pick = rangePick(from, to) }
    val summary = when {
        from.isBlank() -> null
        to.isBlank() || to == from -> strings.date(from)
        else -> "${strings.date(from)} – ${strings.date(to)}"
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepDateHeader(label, summary, tag, open, Modifier) { focus.clearFocus(force = true); open = !open; if (open) onOpen() }
        if (open) {
            WhenPicker(
                pick, { next ->
                    val closing = next.endDay != null && next.endDay != pick.endDay
                    pick = next
                    onChange(fromOf(next), toOf(next))
                    if (closing) open = false
                },
                latestSelectable(today, allowFuture), tag, showToday = false, showEnd = true
            )
            if (pick.start != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { focus.clearFocus(force = true); open = false }, modifier = Modifier.testTag("$tag-done")) { Text(strings.text(UiText.COMMON_OK)) }
            }
        }
    }
}

/**
 * A flexible "when": the caller owns the [WhenPick] (nothing picked = some time in the past, undated). [showEnd] adds the optional
 * *Until* step for a longer stay. The header summarises the pick; [onPick] receives every change.
 */
@Composable
internal fun StepWhenField(
    pick: WhenPick, onPick: (WhenPick) -> Unit, label: String, tag: String, modifier: Modifier = Modifier,
    showEnd: Boolean = true, allowFuture: Boolean = false, enabled: Boolean = true,
    todayOverride: LocalDate? = null
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val fallbackToday = rememberToday()
    val today = todayOverride ?: fallbackToday
    var open by remember { mutableStateOf(false) }
    val summary = pickSummary(pick, strings.text(UiTextEntity.CHECKIN_TODAY), strings.text(UiTextEntity.CHECKIN_UNDATED), strings::shortMonthName)
    LaunchedEffect(enabled) {
        if (!enabled && open) {
            focus.clearFocus(force = true)
            open = false
        }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepDateHeader(label, summary, tag, open && enabled, Modifier, enabled = enabled) {
            focus.clearFocus(force = true)
            open = !open
        }
        if (open && enabled) {
            WhenPicker(pick, onPick, latestSelectable(today, allowFuture), tag, showToday = !allowFuture, showEnd = showEnd)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { focus.clearFocus(force = true); open = false }, modifier = Modifier.testTag("$tag-done")) { Text(strings.text(UiText.COMMON_OK)) }
            }
        }
    }
}

private fun monthPick(value: String): WhenPick {
    val parts = value.trim().split('-')
    val year = parts.getOrNull(0)?.toIntOrNull()
    val month = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 }
    return if (year != null && month != null) WhenPick(year = year, month = month) else WhenPick()
}

/** One historical month as `yyyy-MM` (blank = not set), tap-only Year -> Month without fabricating a day. */
@Composable
internal fun StepMonthField(
    value: String, onValueChange: (String) -> Unit, label: String, tag: String, modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val today = rememberToday()
    var open by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(monthPick(value)) }
    LaunchedEffect(value) {
        val current = if (pick.year != null && pick.month != null) "${pick.year}-${pick.month.toString().padStart(2, '0')}" else ""
        if (value != current) pick = monthPick(value)
    }
    val summary = value.takeIf { it.length == 7 && it[4] == '-' }?.let { raw ->
        raw.takeLast(2).toIntOrNull()?.takeIf { it in 1..12 }?.let { m -> "${strings.monthName(m)} ${raw.take(4)}" }
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepDateHeader(label, summary, tag, open, Modifier) { focus.clearFocus(force = true); open = !open }
        if (open) {
            WhenPicker(
                pick, { next ->
                    val cleaned = WhenPick(year = next.year, month = next.month)
                    pick = cleaned
                    if (cleaned.year != null && cleaned.month != null) {
                        focus.clearFocus(force = true)
                        onValueChange("${cleaned.year}-${cleaned.month.toString().padStart(2, '0')}")
                        open = false
                    } else if (value.isNotBlank()) {
                        onValueChange("")
                    }
                },
                today, tag, showToday = false, showEnd = false, showDay = false
            )
        }
    }
}

/** One historical year as `yyyy` (blank = not set), tap-only Year without fabricating a month or day. */
@Composable
internal fun StepYearField(
    value: String, onValueChange: (String) -> Unit, label: String, tag: String, modifier: Modifier = Modifier,
) {
    val focus = LocalFocusManager.current
    val today = rememberToday()
    var open by remember { mutableStateOf(false) }
    var pick by remember { mutableStateOf(value.trim().toIntOrNull()?.let { WhenPick(year = it) } ?: WhenPick()) }
    LaunchedEffect(value) {
        val current = pick.year?.toString().orEmpty()
        if (value != current) pick = value.trim().toIntOrNull()?.let { WhenPick(year = it) } ?: WhenPick()
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        StepDateHeader(label, value.takeIf { it.length == 4 }, tag, open, Modifier) { focus.clearFocus(force = true); open = !open }
        if (open) {
            WhenPicker(
                pick, { next ->
                    val cleaned = WhenPick(year = next.year)
                    pick = cleaned
                    if (cleaned.year != null) {
                        focus.clearFocus(force = true)
                        onValueChange(cleaned.year.toString())
                        open = false
                    } else if (value.isNotBlank()) {
                        onValueChange("")
                    }
                },
                today, tag, showToday = false, showEnd = false, showMonth = false, showDay = false
            )
        }
    }
}
