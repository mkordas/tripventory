package io.tripventory.compose.explore

import io.tripventory.shared.domain.CheckInWhen
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/**
 * What the *Mark visited* picker holds. Nothing picked means "some time in the past" (undated, Tier E): a lazy user can confirm at once.
 * Each step refines the previous one: year, then month, then day, then (optionally) the last day of a longer stay.
 */
internal data class WhenPick(
    val today: Boolean = false,
    val year: Int? = null,
    val month: Int? = null,
    val day: Int? = null,
    val endDay: LocalDate? = null
) {
    companion object
    val start: LocalDate? get() = if (year != null && month != null && day != null) LocalDate(year, month, day) else null

    fun toCheckInWhen(): CheckInWhen = when {
        today -> CheckInWhen.Today
        year == null -> CheckInWhen.Undated
        month == null -> CheckInWhen.Year(year)
        day == null -> CheckInWhen.Month(year, month)
        else -> {
            val first = LocalDate(year, month, day)
            val last = endDay
            if (last == null || last <= first) CheckInWhen.ExactDate(first) else CheckInWhen.Range(first, last)
        }
    }

    /** Tapping the chosen value again clears it and everything chosen after it. */
    fun pickToday(): WhenPick = if (today) WhenPick() else WhenPick(today = true)
    fun pickYear(value: Int): WhenPick = if (year == value) WhenPick() else WhenPick(year = value)
    fun pickMonth(value: Int): WhenPick = if (month == value) copy(month = null, day = null, endDay = null) else copy(month = value, day = null, endDay = null)
    fun pickDay(value: Int): WhenPick = if (day == value) copy(day = null, endDay = null) else copy(day = value, endDay = null)
    fun pickEnd(value: LocalDate): WhenPick = if (endDay == value) copy(endDay = null) else copy(endDay = value)
}

internal fun daysInMonth(year: Int, month: Int): Int {
    val first = LocalDate(year, month, 1)
    return first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1)).dayOfMonth
}

/** The latest month of [year] that is not in the future. */
internal fun lastSelectableMonth(year: Int, today: LocalDate): Int = if (year >= today.year) today.monthNumber else 12

/** The latest day of that month that is not in the future. */
internal fun lastSelectableDay(year: Int, month: Int, today: LocalDate): Int =
    if (year == today.year && month == today.monthNumber) today.dayOfMonth else daysInMonth(year, month)

/** Years shown as one-tap chips, newest first. */
internal fun recentYears(today: LocalDate, count: Int = 8): List<Int> = (today.year downTo today.year - count + 1).toList()

/** Decades offered under *Earlier*, newest first, for years older than the recent chips (covers 1900+ birth years and childhood trips). */
internal fun earlierDecades(today: LocalDate, recentCount: Int = 8): List<Int> {
    val newestEarlier = today.year - recentCount
    return (newestEarlier / 10 * 10 downTo 1900 step 10).toList()
}

internal fun yearsOfDecade(decade: Int, today: LocalDate, recentCount: Int = 8): List<Int> =
    (decade..decade + 9).filter { it <= today.year - recentCount && it >= 1900 }.sortedDescending()

/** First day of the month [offset] months after the month of [start]; the end-day grid shows this month. */
internal fun endMonthStart(start: LocalDate, offset: Int): LocalDate = LocalDate(start.year, start.monthNumber, 1).plus(DatePeriod(months = offset))

internal fun canShowNextEndMonth(start: LocalDate, offset: Int, today: LocalDate): Boolean = endMonthStart(start, offset + 1) <= today

/** Days of the end grid: later than the start day, not in the future. */
internal fun endDays(start: LocalDate, offset: Int, today: LocalDate): List<LocalDate> {
    val first = endMonthStart(start, offset)
    return (1..daysInMonth(first.year, first.monthNumber)).map { LocalDate(first.year, first.monthNumber, it) }
        .filter { it > start && it <= today }
}

/** Human summary of the pick ("2023", "Jun 2023", "14 Jun 2023", "14–18 Jun 2023"); [monthName] gives a localized short month. */
internal fun pickSummary(pick: WhenPick, todayLabel: String, undatedLabel: String, monthName: (Int) -> String): String {
    val year = pick.year
    val month = pick.month
    val day = pick.day
    val end = pick.endDay
    return when {
        pick.today -> todayLabel
        year == null -> undatedLabel
        month == null -> "$year"
        day == null -> "${monthName(month)} $year"
        end == null || end <= LocalDate(year, month, day) -> "$day ${monthName(month)} $year"
        end.year == year && end.monthNumber == month -> "$day–${end.dayOfMonth} ${monthName(month)} $year"
        end.year == year -> "$day ${monthName(month)} – ${end.dayOfMonth} ${monthName(end.monthNumber)} $year"
        else -> "$day ${monthName(month)} $year – ${end.dayOfMonth} ${monthName(end.monthNumber)} ${end.year}"
    }
}

/** Parses a user-typed ISO date; null when it is not a real calendar date. */
internal fun parseIsoDate(text: String): LocalDate? = runCatching { LocalDate.parse(text.trim()) }.getOrNull()

/** Rebuilds the picker state of a stored visit (precision and ISO dates), so editing starts from what was saved. */
internal fun WhenPick.Companion.fromVisit(precision: String, startsOn: String?, endsOn: String?): WhenPick {
    val start = startsOn?.let(::parseIsoDate)
    return when {
        start == null || precision == "UNKNOWN" -> WhenPick()
        precision == "YEAR" -> WhenPick(year = start.year)
        precision == "MONTH" -> WhenPick(year = start.year, month = start.monthNumber)
        else -> {
            val end = endsOn?.let(::parseIsoDate)
            WhenPick(year = start.year, month = start.monthNumber, day = start.dayOfMonth, endDay = end?.takeIf { precision == "DATE_RANGE" && it > start })
        }
    }
}

/** How many months after the start's month the end day lies (the end-day grid starts there). */
internal fun endMonthOffsetOf(start: LocalDate, end: LocalDate?): Int =
    if (end == null) 0 else ((end.year - start.year) * 12 + end.monthNumber - start.monthNumber).coerceAtLeast(0)
