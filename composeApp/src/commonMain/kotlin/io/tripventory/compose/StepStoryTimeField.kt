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
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
 *   (Northern meteorological convention: Mar–May, Jun–Aug, Sep–Nov, Dec–Feb), approximate flag,
 *   open-ended bounds, and unknown.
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
                    label = { Text(strings.text(UiTextStory.TIME_MODE_SEASON)) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-mode-season")
                )
                FilterChip(
                    selected = mode == StoryTimeMode.OPEN_ENDED,
                    onClick = { focus.clearFocus(force = true); mode = StoryTimeMode.OPEN_ENDED },
                    label = { Text(strings.text(UiTextStory.TIME_MODE_OPEN_ENDED)) },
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
                    val startMonth = value.startsOn?.drop(5)?.take(2)?.toIntOrNull()
                    val endMonth = value.endsOn?.drop(5)?.take(2)?.toIntOrNull() ?: startMonth
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        (1..12).forEach { m ->
                            val selected = value.precision == "MONTH_RANGE" && startMonth != null && endMonth != null && m in startMonth..endMonth
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    focus.clearFocus(force = true)
                                    val isActiveRange = value.precision == "MONTH_RANGE" && startMonth != null && endMonth != null
                                    // Restart a fresh single-month anchor if a multi-month range is already complete.
                                    val (nextStart, nextEnd) = if (!isActiveRange || startMonth != endMonth) {
                                        m to m
                                    } else {
                                        minOf(startMonth, m) to maxOf(startMonth, m)
                                    }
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
                    val startYear = value.startsOn?.take(4)?.toIntOrNull()
                    val endYear = value.endsOn?.take(4)?.toIntOrNull()
                    val anchorYear = startYear ?: endYear
                    if (mode == StoryTimeMode.OPEN_ENDED) {
                        val displayYear = anchorYear?.toString() ?: "…"
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf("BEFORE" to UiTextStory.TIME_BEFORE_YEAR, "AFTER" to UiTextStory.TIME_AFTER_YEAR).forEach { (dir, key) ->
                                FilterChip(
                                    selected = value.openEndDirection == dir,
                                    onClick = {
                                        focus.clearFocus(force = true)
                                        onValueChange(
                                            StoryTimeDto(
                                                precision = "OPEN_ENDED",
                                                semantics = "WINDOW",
                                                startsOn = if (dir == "AFTER" && anchorYear != null) "$anchorYear-01-01" else null,
                                                endsOn = if (dir == "BEFORE" && anchorYear != null) "$anchorYear-12-31" else null,
                                                openEndDirection = dir,
                                                approximate = value.approximate
                                            )
                                        )
                                    },
                                    label = { Text(strings.text(key, displayYear)) },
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
                            // Restart fresh when a multi-year range is already selected.
                            val hasCompleteRange = value.precision == "YEAR_RANGE" && startYear != null && endYear != null && startYear != endYear
                            val (startY, endY) = if (hasCompleteRange || anchorYear == null) {
                                y to y
                            } else {
                                minOf(anchorYear, y) to maxOf(anchorYear, y)
                            }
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
                                label = { Text(strings.text(UiTextStory.TIME_DECADE_LABEL, dec)) },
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
                                    val (startIso, endIso) = seasonDateBounds(y, code)
                                    onValueChange(
                                        StoryTimeDto(
                                            precision = "SEASON",
                                            semantics = "WINDOW",
                                            startsOn = startIso,
                                            endsOn = endIso,
                                            season = code,
                                            hemisphere = "NORTHERN",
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
                        focus.clearFocus(force = true)
                        val s = value.season ?: "SUMMER"
                        val (startIso, endIso) = seasonDateBounds(pickedY, s)
                        onValueChange(
                            value.copy(
                                precision = "SEASON",
                                season = s,
                                hemisphere = "NORTHERN",
                                startsOn = startIso,
                                endsOn = endIso
                            )
                        )
                    })
                }
            }

            // Window vs Duration + Approximate controls (never invent exact stay length!)
            if (value.precision != "UNKNOWN") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    FilterChip(
                        selected = value.semantics == "WINDOW",
                        onClick = { focus.clearFocus(force = true); onValueChange(value.copy(semantics = "WINDOW")) },
                        label = { Text(strings.text(UiTextStory.TIME_WINDOW)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-sem-window")
                    )
                    FilterChip(
                        selected = value.semantics == "DURATION",
                        onClick = { focus.clearFocus(force = true); onValueChange(value.copy(semantics = "DURATION")) },
                        label = { Text(strings.text(UiTextStory.TIME_DURATION)) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("$tag-sem-duration")
                    )
                    FilterChip(
                        selected = value.approximate,
                        onClick = { focus.clearFocus(force = true); onValueChange(value.copy(approximate = !value.approximate)) },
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

/** Northern meteorological season bounds; WINTER spans Dec 1 of [year] through the last day of Feb [year]+1. */
private fun seasonDateBounds(year: Int, seasonCode: String): Pair<String, String> = when (seasonCode.uppercase()) {
    "SPRING" -> LocalDate(year, 3, 1).toString() to LocalDate(year, 5, 31).toString()
    "SUMMER" -> LocalDate(year, 6, 1).toString() to LocalDate(year, 8, 31).toString()
    "AUTUMN" -> LocalDate(year, 9, 1).toString() to LocalDate(year, 11, 30).toString()
    else -> {
        val nextYear = year + 1
        LocalDate(year, 12, 1).toString() to
            LocalDate(nextYear, 2, io.tripventory.compose.explore.daysInMonth(nextYear, 2)).toString()
    }
}

/**
 * Shared tap-only decade → year selector reaching back to 1900 (zero typing or popups).
 * Reused by both [StepStoryTimeField] and `TapOnlyBirthYearPicker`.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DecadeAndYearRow(
    today: LocalDate,
    selectedYear: Int?,
    onSelectYear: (Int) -> Unit,
    decadeChipMode: Boolean = true,
    activeDecadeOverride: Int? = null,
    onActiveDecadeChange: ((Int?) -> Unit)? = null,
    decadeTagPrefix: String? = null,
    yearTagPrefix: String? = null,
    onSelectDecadeBack: (() -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var localDecade by remember(selectedYear) { mutableStateOf(selectedYear?.let { it / 10 * 10 }) }
    val activeDecade = if (onActiveDecadeChange != null) activeDecadeOverride else localDecade
    val setDecade: (Int?) -> Unit = { next ->
        focus.clearFocus(force = true)
        if (onActiveDecadeChange != null) onActiveDecadeChange(next) else localDecade = next
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
        if (decadeChipMode || activeDecade == null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                earlierDecades(today).reversed().forEach { dec ->
                    val label = strings.text(UiTextStory.TIME_DECADE_LABEL, dec)
                    val mod = Modifier.heightIn(min = 48.dp)
                        .then(if (decadeTagPrefix != null) Modifier.testTag("$decadeTagPrefix$dec") else Modifier)
                    if (decadeChipMode) {
                        FilterChip(
                            selected = activeDecade == dec,
                            onClick = { setDecade(if (activeDecade == dec) null else dec) },
                            label = { Text(label) },
                            modifier = mod
                        )
                    } else {
                        OutlinedButton(onClick = { setDecade(dec) }, modifier = mod) { Text(label) }
                    }
                }
            }
        }
        activeDecade?.let { dec ->
            val maxY = (dec + 9).coerceAtMost(today.year)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onSelectDecadeBack != null) {
                    TextButton(
                        onClick = { focus.clearFocus(force = true); onSelectDecadeBack() },
                        modifier = Modifier.heightIn(min = 48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = strings.text(UiTextStory.CONTEXT_DECADE_PREV)
                        )
                    }
                }
                (dec..maxY).forEach { y ->
                    val mod = Modifier.heightIn(min = 48.dp)
                        .then(if (yearTagPrefix != null) Modifier.testTag("$yearTagPrefix$y") else Modifier)
                    if (decadeChipMode) {
                        FilterChip(
                            selected = selectedYear == y,
                            onClick = { focus.clearFocus(force = true); onSelectYear(y) },
                            label = { Text("$y") },
                            modifier = mod
                        )
                    } else {
                        OutlinedButton(
                            onClick = { focus.clearFocus(force = true); onSelectYear(y) },
                            modifier = mod
                        ) { Text("$y") }
                    }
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
