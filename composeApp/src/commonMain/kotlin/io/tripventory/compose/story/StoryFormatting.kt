package io.tripventory.compose.story

import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.StoryTimeDto
import kotlinx.datetime.LocalDate
import kotlin.time.Clock

/**
 * Shared localized formatting utilities for Travel Story (§3.2, §3.3, §12).
 * Replaces the former `StoryPalette.kt` hardcoded palette file (UI now uses
 * `MaterialTheme.colorScheme` and `TripventorySemanticColors` directly).
 */
internal fun formatStoryPeriod(time: StoryTimeDto, strings: UiStrings): String {
    val raw = time.rawExpression?.takeIf { it.isNotBlank() }
    if (raw != null && raw.matches(Regex("--(0[1-9]|1[0-2])"))) return strings.monthName(raw.drop(2).toInt())
    val start = time.startsOn?.takeIf { it.isNotBlank() }
    val end = time.endsOn?.takeIf { it.isNotBlank() }
    return when (time.precision.uppercase()) {
        "EXACT_DAY" -> start?.let { runCatching { strings.date(it) }.getOrDefault(it) } ?: raw ?: ""
        "MONTH" -> start?.let { formatYearMonth(it, strings) } ?: raw ?: ""
        "MONTH_RANGE" -> {
            val s = start?.let { formatYearMonth(it, strings) }
            val e = end?.let { formatYearMonth(it, strings) }
            if (s != null && e != null && s != e) "$s – $e" else s ?: raw ?: ""
        }
        "YEAR" -> start?.take(4) ?: raw ?: ""
        "YEAR_RANGE" -> {
            val s = start?.take(4)
            val e = end?.take(4)
            if (s != null && e != null && s != e) "$s–$e" else raw ?: s ?: ""
        }
        "SEASON" -> {
            val seasonLabel = when (time.season?.uppercase()) {
                "SPRING" -> strings.text(UiTextStory.SEASON_SPRING)
                "SUMMER" -> strings.text(UiTextStory.SEASON_SUMMER)
                "AUTUMN" -> strings.text(UiTextStory.SEASON_AUTUMN)
                "WINTER" -> strings.text(UiTextStory.SEASON_WINTER)
                else -> null
            }
            listOfNotNull(seasonLabel, start?.take(4)).joinToString(" ").ifBlank { raw ?: "" }
        }
        "DECADE" -> time.decade?.let { strings.text(UiTextStory.TIME_DECADE_LABEL, it) } ?: raw ?: ""
        "DATE_RANGE" -> {
            val s = start?.let { runCatching { strings.date(it) }.getOrDefault(it) }
            val e = end?.let { runCatching { strings.date(it) }.getOrDefault(it) }
            if (s != null && e != null && s != e) "$s – $e" else s ?: raw ?: ""
        }
        "OPEN_ENDED" -> {
            val year = start?.take(4) ?: end?.take(4)
            when (time.openEndDirection?.uppercase()) {
                "BEFORE" -> if (year != null) strings.text(UiTextStory.TIME_BEFORE_YEAR, year) else raw ?: ""
                "AFTER" -> if (year != null) strings.text(UiTextStory.TIME_AFTER_YEAR, year) else raw ?: ""
                else -> raw ?: year ?: ""
            }
        }
        "APPROXIMATE" -> {
            val anchor = start?.take(4)
            if (anchor != null) strings.text(UiTextStory.TIME_APPROX, anchor) else raw ?: ""
        }
        else -> raw ?: ""
    }
}

private fun formatYearMonth(iso: String, strings: UiStrings): String {
    val parts = iso.take(7).split("-")
    val y = parts.getOrNull(0)?.toIntOrNull() ?: return iso.take(7)
    val m = parts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..12 } ?: return "$y"
    return "${strings.shortMonthName(m)} $y"
}

internal fun formatElapsedClock(totalSeconds: Int): String {
    val safe = totalSeconds.coerceAtLeast(0)
    val mins = safe / 60
    val secs = safe % 60
    return "${mins.toString().padStart(2, '0')}:${secs.toString().padStart(2, '0')}"
}

internal fun currentUtcYear(): Int {
    val now = Clock.System.now()
    return LocalDate.fromEpochDays((now.epochSeconds / 86_400L).toInt()).year
}
