package io.tripventory.shared.domain

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** What the user picked in the *Mark Visited* sheet; each choice maps to one visit date precision. */
sealed interface CheckInWhen {
    data object Today : CheckInWhen
    data class ExactDate(val date: LocalDate) : CheckInWhen
    data class Range(val start: LocalDate, val end: LocalDate) : CheckInWhen
    data class Month(val year: Int, val month: Int) : CheckInWhen
    data class Year(val year: Int) : CheckInWhen
    data object Undated : CheckInWhen
}

/** The precision and dates sent to `POST /api/v1/visits`; dates are ISO `yyyy-MM-dd` strings. */
data class CheckInDates(val precision: String, val startsOn: String?, val endsOn: String?) {
    companion object {
        /** Resolves a choice to API fields, or null when it is invalid (reversed range, future date, bad month). Nothing is invented (Tier E). */
        fun resolve(choice: CheckInWhen, today: LocalDate): CheckInDates? = when (choice) {
            CheckInWhen.Today -> CheckInDates("EXACT_DAY", today.toString(), today.toString())
            is CheckInWhen.ExactDate -> choice.date.takeIf { it <= today }?.let { CheckInDates("EXACT_DAY", it.toString(), it.toString()) }
            is CheckInWhen.Range ->
                if (choice.start <= choice.end && choice.end <= today) CheckInDates("DATE_RANGE", choice.start.toString(), choice.end.toString()) else null
            is CheckInWhen.Month -> {
                if (choice.month !in 1..12 || choice.year !in 1900..today.year) null else {
                    val first = LocalDate(choice.year, choice.month, 1)
                    val last = first.plus(DatePeriod(months = 1)).plus(DatePeriod(days = -1))
                    if (first > today) null else CheckInDates("MONTH", first.toString(), last.toString())
                }
            }
            is CheckInWhen.Year ->
                if (choice.year in 1900..today.year) CheckInDates("YEAR", "${choice.year}-01-01", "${choice.year}-12-31") else null
            CheckInWhen.Undated -> CheckInDates("UNKNOWN", null, null)
        }
    }
}
