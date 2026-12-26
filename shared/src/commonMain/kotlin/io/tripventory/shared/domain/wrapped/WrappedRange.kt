package io.tripventory.shared.domain.wrapped

import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus

/** The whole recorded interval of an item, in local calendar days (inclusive). A month-precision visit spans that whole month. */
data class WrappedSpan(val start: LocalDate, val end: LocalDate) {
    companion object {
        fun day(date: LocalDate) = WrappedSpan(date, date)
        fun month(year: Int, month: Int): WrappedSpan {
            val first = LocalDate(year, month, 1)
            return WrappedSpan(first, first.plus(1, DateTimeUnit.MONTH).plus(-1, DateTimeUnit.DAY))
        }
        fun year(year: Int) = WrappedSpan(LocalDate(year, 1, 1), LocalDate(year, 12, 31))

        /** A visit or trip needs two recorded bounds. A missing end is not a single-day record. */
        fun closed(start: LocalDate?, end: LocalDate?): WrappedSpan? =
            if (start == null || end == null || end < start) null else WrappedSpan(start, end)

        /** Local arrival can precede departure across the date line. Both endpoints are required. */
        fun flight(departure: LocalDate?, arrival: LocalDate?): WrappedSpan? =
            if (departure == null || arrival == null) null else WrappedSpan(minOf(departure, arrival), maxOf(departure, arrival))

        /** Spans two ISO dates; null when either is missing, malformed or reversed (an unknown interval is never guessed, Tier E). */
        fun of(from: String?, to: String? = from): WrappedSpan? {
            val a = from?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
            val b = to?.take(10)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return null
            return closed(a, b)
        }
    }
}

/**
 * An inclusive local date range for a journey deck (TV-375). An item belongs to the range only when its whole recorded interval lies
 * inside it, so a range that cuts a trip or a month-precision visit in two leaves that item out.
 */
data class WrappedRange(val start: LocalDate, val end: LocalDate) {
    init { require(start <= end) { "range start after end" } }

    fun contains(span: WrappedSpan?): Boolean = span != null && span.start >= start && span.end <= end

    /** True when the range crosses a New Year, so months need their year. */
    val spansYears: Boolean get() = start.year != end.year

    companion object {
        /** Parses two ISO days; a blank [to] makes a one-day range. Null when [from] is blank or either date is invalid or reversed. */
        fun parse(from: String, to: String): WrappedRange? {
            val a = runCatching { LocalDate.parse(from.trim()) }.getOrNull() ?: return null
            val b = if (to.isBlank()) a else runCatching { LocalDate.parse(to.trim()) }.getOrNull() ?: return null
            return if (b < a) null else WrappedRange(a, b)
        }
    }
}
