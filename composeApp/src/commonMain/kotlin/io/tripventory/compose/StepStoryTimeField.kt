package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.WhenPick
import io.tripventory.compose.explore.WhenPicker
import io.tripventory.compose.explore.earlierDecades
import io.tripventory.compose.explore.parseIsoDate
import io.tripventory.compose.story.UiTextStory
import io.tripventory.compose.story.formatStoryPeriod
import io.tripventory.shared.api.StoryTimeDto
import kotlinx.datetime.LocalDate

private enum class StoryTimeMode {
    UNKNOWN, DATE_OR_RANGE, MONTH_RANGE, YEAR_RANGE, DECADE, SEASON, OPEN_ENDED
}

/**
 * Shared tap-only temporal field extending Tripventory's canonical [WhenPicker] (§3.2).
 *
 * - Zero typed dates and zero popup dialogs.
 * - Always clears focus before collapsing or changing active chip trees (Compose Web safety).
 * - Preserves `WINDOW` ("sometime within") vs `DURATION` ("stayed the whole time") honesty.
 * - Supports exact day, month, year, date range, month range, year range, decade, season
 *   (hemisphere-aware), approximate flag, open-ended bounds, and unknown.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun StepStoryTimeField(
    value: StoryTimeDto,
    onValueChange: (StoryTimeDto) -> Unit,
    label: String,
    tag: String,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val today = rememberToday()
    var open by remember { mutableStateOf(false) }
    var mode by remember(value.precision) { mutableStateOf(initialModeFor(value)) }
    val summary = formatStoryPeriod(value, strings).ifBlank { strings.text(UiTextStory.EDITOR_UNKNOWN) }
    val scheme = MaterialTheme.colorScheme

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Surface(
            onClick = { focus.clearFocus(force = true); open = !open },
            shape = MaterialTheme.shapes.small,
            color = scheme.surface.copy(alpha = 0f),
            border = BorderStroke(if (open) 1.5.dp else 1.dp, if (open) scheme.primary else scheme.outline),
            modifier = Modifier.fillMaxWidth().testTag(tag)
        ) {
            Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                    Text(label, style = MaterialTheme.typography.labelSmall, color = if (open) scheme.primary else scheme.onSurfaceVariant)
                    Text(summary, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
                }
                Icon(Icons.Default.DateRange, contentDescription = null, tint = if (open) scheme.primary else scheme.onSurfaceVariant)
            }
        }

        if (open) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterChip(
                    selected = mode == StoryTimeMode.UNKNOWN,
                    onClick = {
                        focus.clearFocus(force = true)
                        mode = StoryTimeMode.UNKNOWN
                        onValueChange(StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED"))
                    },
                    label = { Text(strings.text(UiTextStory.EDITOR_UNKNOWN)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-unknown")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.DATE_OR_RANGE,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.DATE_OR_RANGE },
                    label = { Text(strings.text(UiTextEntity.CHECKIN_STEP_DAY)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-date")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.MONTH_RANGE,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.MONTH_RANGE },
                    label = { Text(strings.text(UiTextStory.TIME_MONTH_RANGE)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-month-range")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.YEAR_RANGE,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.YEAR_RANGE },
                    label = { Text(strings.text(UiTextStory.TIME_YEAR_RANGE)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-year-range")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.DECADE,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.DECADE },
                    label = { Text(strings.text(UiTextStory.TIME_DECADE)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-decade")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.SEASON,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.SEASON },
                    label = { Text(strings.text(UiTextStory.SEASON_SUMMER)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-season")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.OPEN_ENDED,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.OPEN_ENDED },
                    label = { Text(strings.text(UiTextStory.TIME_BEFORE_YEAR, "…")) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-open")
                )
            }

            when (mode) {
                StoryTimeMode.UNKNOWN -> Unit
                StoryTimeMode.DATE_OR_RANGE -> {
                    val currentPick = remember(value.startsOn, value.endsOn, value.precision) { storyTimeToWhenPick(value) }
                    WhenPicker(
                        pick = currentPick,
                        onPickRaw = { next ->
                            val dto = whenPickToStoryTime(next, value.semantics, value.approximate)
                            onValueChange(dto)
                        },
                        today = today,
                        tagPrefix = "$tag-when",
                        showToday = false,
                        showEnd = true
                    )
                }
                StoryTimeMode.MONTH_RANGE -> {
                    val year = value.startsOn?.take(4)?.toIntOrNull() ?: today.year
                    val startMonth = value.startsOn?.drop(5)?.take(2)?.toIntOrNull() ?: 1
                    val endMonth = value.endsOn?.drop(5)?.take(2)?.toIntOrNull() ?: startMonth
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..12).forEach { m ->
                            val selected = m in startMonth..endMonth && value.precision == "MONTH_RANGE"
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    focus.clearFocus(force = true)
                                    val nextStart = minOf(startMonth, m)
                                    val nextEnd = if (value.precision != "MONTH_RANGE") m else maxOf(startMonth, m)
                                    val startIso = LocalDate(year, nextStart, 1).toString()
                                    val endDay = io.tripventory.compose.explore.daysInMonth(year, nextEnd)
                                    val endIso = LocalDate(year, nextEnd, endDay).toString()
                                    onValueChange(
                                        value.copy(
                                            precision = "MONTH_RANGE",
                                            semantics = value.semantics.takeIf { it in setOf("WINDOW", "DURATION") } ?: "WINDOW",
                                            startsOn = startIso,
                                            endsOn = endIso
                                        )
                                    )
                                },
                                label = { Text(strings.shortMonthName(m)) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
                StoryTimeMode.YEAR_RANGE, StoryTimeMode.OPEN_ENDED -> {
                    val anchorYear = value.startsOn?.take(4)?.toIntOrNull() ?: value.endsOn?.take(4)?.toIntOrNull()
                    if (mode == StoryTimeMode.OPEN_ENDED) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("BEFORE" to UiTextStory.TIME_BEFORE_YEAR, "AFTER" to UiTextStory.TIME_AFTER_YEAR).forEach { (dir, key) ->
                                FilterChip(
                                    selected = value.openEndDirection == dir,
                                    onClick = {
                                        val y = anchorYear ?: today.year
                                        onValueChange(
                                            StoryTimeDto(
                                                precision = "OPEN_ENDED",
                                                semantics = "WINDOW",
                                                startsOn = if (dir == "AFTER") "$y-01-01" else null,
                                                endsOn = if (dir == "BEFORE") "$y-12-31" else null,
                                                openEndDirection = dir,
                                                approximate = value.approximate
                                            )
                                        )
                                    },
                                    label = { Text(strings.text(key, (anchorYear ?: today.year).toString())) },
                                    modifier = Modifier.heightIn(min = 48.dp)
                                )
                            }
                        }
                    }
                    DecadeAndYearRow(today = today, selectedYear = anchorYear, onSelectYear = { y ->
                        focus.clearFocus(force = true)
                        if (mode == StoryTimeMode.OPEN_ENDED) {
                            val dir = value.openEndDirection ?: "BEFORE"
                            onValueChange(
                                StoryTimeDto(
                                    precision = "OPEN_ENDED",
                                    semantics = "WINDOW",
                                    startsOn = if (dir == "AFTER") "$y-01-01" else null,
                                    endsOn = if (dir == "BEFORE") "$y-12-31" else null,
                                    openEndDirection = dir,
                                    approximate = value.approximate
                                )
                            )
                        } else {
                            val startY = anchorYear?.let { minOf(it, y) } ?: y
                            val endY = anchorYear?.let { maxOf(it, y) } ?: y
                            onValueChange(
                                StoryTimeDto(
                                    precision = if (startY == endY) "YEAR" else "YEAR_RANGE",
                                    semantics = value.semantics.takeIf { it in setOf("WINDOW", "DURATION") } ?: "WINDOW",
                                    startsOn = "$startY-01-01",
                                    endsOn = "$endY-12-31",
                                    approximate = value.approximate
                                )
                            )
                        }
                    })
                }
                StoryTimeMode.DECADE -> {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        earlierDecades(today).reversed().forEach { dec ->
                            FilterChip(
                                selected = value.decade == dec,
                                onClick = {
                                    focus.clearFocus(force = true)
                                    onValueChange(
                                        StoryTimeDto(
                                            precision = "DECADE",
                                            semantics = "WINDOW",
                                            startsOn = "$dec-01-01",
                                            endsOn = "${(dec + 9).coerceAtMost(today.year)}-12-31",
                                            decade = dec,
                                            approximate = value.approximate
                                        )
                                    )
                                },
                                label = { Text("${dec}s") },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                }
                StoryTimeMode.SEASON -> {
                    val y = value.startsOn?.take(4)?.toIntOrNull() ?: today.year
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            "SPRING" to UiTextStory.SEASON_SPRING,
                            "SUMMER" to UiTextStory.SEASON_SUMMER,
                            "AUTUMN" to UiTextStory.SEASON_AUTUMN,
                            "WINTER" to UiTextStory.SEASON_WINTER
                        ).forEach { (code, key) ->
                            FilterChip(
                                selected = value.season == code,
                                onClick = {
                                    focus.clearFocus(force = true)
                                    val (sm, em) = when (code) {
                                        "SPRING" -> 3 to 5
                                        "SUMMER" -> 6 to 8
                                        "AUTUMN" -> 9 to 11
                                        else -> 12 to 12
                                    }
                                    onValueChange(
                                        StoryTimeDto(
                                            precision = "SEASON",
                                            semantics = "WINDOW",
                                            startsOn = LocalDate(y, sm, 1).toString(),
                                            endsOn = LocalDate(y, em, io.tripventory.compose.explore.daysInMonth(y, em)).toString(),
                                            season = code,
                                            hemisphere = value.hemisphere ?: "NORTHERN",
                                            approximate = value.approximate
                                        )
                                    )
                                },
                                label = { Text(strings.text(key)) },
                                modifier = Modifier.heightIn(min = 48.dp)
                            )
                        }
                    }
                    DecadeAndYearRow(today = today, selectedYear = y, onSelectYear = { pickedY ->
                        val s = value.season ?: "SUMMER"
                        val (sm, em) = when (s) {
                            "SPRING" -> 3 to 5
                            "SUMMER" -> 6 to 8
                            "AUTUMN" -> 9 to 11
                            else -> 12 to 12
                        }
                        onValueChange(
                            value.copy(
                                precision = "SEASON",
                                season = s,
                                startsOn = LocalDate(pickedY, sm, 1).toString(),
                                endsOn = LocalDate(pickedY, em, io.tripventory.compose.explore.daysInMonth(pickedY, em)).toString()
                            )
                        )
                    })
                }
            }

            // Window vs Duration + Approximate controls (never invent exact stay length!)
            if (value.precision != "UNKNOWN") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = value.semantics != "DURATION",
                        onClick = { onValueChange(value.copy(semantics = "WINDOW")) },
                        label = { Text(strings.text(UiTextStory.TIME_WINDOW)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-sem-window")
                    )
                    FilterChip(
                        selected = value.semantics == "DURATION",
                        onClick = { onValueChange(value.copy(semantics = "DURATION")) },
                        label = { Text(strings.text(UiTextStory.TIME_DURATION)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-sem-duration")
                    )
                    FilterChip(
                        selected = value.approximate,
                        onClick = { onValueChange(value.copy(approximate = !value.approximate)) },
                        label = { Text(strings.text(UiTextStory.TIME_APPROXIMATE)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-approx")
                    )
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); open = false },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-done")
                ) { Text(strings.text(UiText.COMMON_OK)) }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DecadeAndYearRow(today: LocalDate, selectedYear: Int?, onSelectYear: (Int) -> Unit) {
    var activeDecade by remember(selectedYear) { mutableStateOf(selectedYear?.let { it / 10 * 10 }) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            earlierDecades(today).reversed().forEach { dec ->
                FilterChip(
                    selected = activeDecade == dec,
                    onClick = { activeDecade = if (activeDecade == dec) null else dec },
                    label = { Text("${dec}s") },
                    modifier = Modifier.heightIn(min = 48.dp)
                )
            }
        }
        activeDecade?.let { dec ->
            val maxY = (dec + 9).coerceAtMost(today.year)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                (dec..maxY).forEach { y ->
                    FilterChip(
                        selected = selectedYear == y,
                        onClick = { onSelectYear(y) },
                        label = { Text("$y") },
                        modifier = Modifier.heightIn(min = 48.dp)
                    )
                }
            }
        }
    }
}

private fun initialModeFor(time: StoryTimeDto): StoryTimeMode = when (time.precision.uppercase()) {
    "EXACT_DAY", "DATE_RANGE", "MONTH", "YEAR" -> StoryTimeMode.DATE_OR_RANGE
    "MONTH_RANGE" -> StoryTimeMode.MONTH_RANGE
    "YEAR_RANGE" -> StoryTimeMode.YEAR_RANGE
    "DECADE" -> StoryTimeMode.DECADE
    "SEASON" -> StoryTimeMode.SEASON
    "OPEN_ENDED" -> StoryTimeMode.OPEN_ENDED
    else -> StoryTimeMode.UNKNOWN
}

private fun storyTimeToWhenPick(time: StoryTimeDto): WhenPick {
    val start = time.startsOn?.let(::parseIsoDate) ?: return WhenPick()
    return when (time.precision.uppercase()) {
        "YEAR" -> WhenPick(year = start.year)
        "MONTH" -> WhenPick(year = start.year, month = start.monthNumber)
        "DATE_RANGE" -> WhenPick(
            year = start.year, month = start.monthNumber, day = start.dayOfMonth,
            endDay = time.endsOn?.let(::parseIsoDate)?.takeIf { it > start }
        )
        else -> WhenPick(year = start.year, month = start.monthNumber, day = start.dayOfMonth)
    }
}

private fun whenPickToStoryTime(pick: WhenPick, currentSemantics: String, approximate: Boolean): StoryTimeDto {
    val y = pick.year ?: return StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED")
    val m = pick.month
    val d = pick.day
    val end = pick.endDay
    val sem = currentSemantics.takeIf { it in setOf("WINDOW", "DURATION") } ?: "WINDOW"
    return when {
        m == null -> StoryTimeDto(precision = "YEAR", semantics = sem, startsOn = "$y-01-01", endsOn = "$y-12-31", approximate = approximate)
        d == null -> {
            val endDay = io.tripventory.compose.explore.daysInMonth(y, m)
            StoryTimeDto(
                precision = "MONTH", semantics = sem,
                startsOn = LocalDate(y, m, 1).toString(),
                endsOn = LocalDate(y, m, endDay).toString(),
                approximate = approximate
            )
        }
        end != null -> StoryTimeDto(
            precision = "DATE_RANGE", semantics = sem,
            startsOn = LocalDate(y, m, d).toString(),
            endsOn = end.toString(),
            approximate = approximate
        )
        else -> {
            val iso = LocalDate(y, m, d).toString()
            StoryTimeDto(precision = "EXACT_DAY", semantics = "POINT", startsOn = iso, endsOn = iso, approximate = approximate)
        }
    }
}
