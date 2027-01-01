package io.tripventory.compose

import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.minus
import kotlinx.datetime.plus

/**
 * The period of the Overview travel card (TV-1023). Figures come from the server for exactly this selection; the client
 * only names it. [encode] is the saved and cache form, so a selection survives recomposition and lazy-list disposal.
 */
internal sealed interface OverviewPeriod {
    data object AllTime : OverviewPeriod
    data class Year(val year: Int) : OverviewPeriod
    data class Month(val year: Int, val month: Int) : OverviewPeriod
    data class Range(val from: LocalDate, val to: LocalDate) : OverviewPeriod
    /** The Era scrubber inside All time: cumulative up to the end of [year]. */
    data class Through(val year: Int) : OverviewPeriod

    /** Inclusive local days of a month or custom range; null for periods the figures request by year. */
    fun days(): ClosedRange<LocalDate>? = when (this) {
        AllTime, is Year, is Through -> null
        is Month -> LocalDate(year, month, 1)..LocalDate(year, month, 1).plus(1, DateTimeUnit.MONTH).minus(1, DateTimeUnit.DAY)
        is Range -> from..to
    }

    fun request(): TravelAnalyticsPeriodRequest = when (this) {
        AllTime -> TravelAnalyticsPeriodRequest()
        is Year -> TravelAnalyticsPeriodRequest(year = year)
        is Month -> TravelAnalyticsPeriodRequest(year = year, month = month)
        is Range -> TravelAnalyticsPeriodRequest(from = from.toString(), to = to.toString())
        is Through -> TravelAnalyticsPeriodRequest(through = year)
    }

    fun encode(): String = when (this) {
        AllTime -> "all"
        is Year -> "y$year"
        is Month -> "m$year-${month.toString().padStart(2, '0')}"
        is Range -> "r$from..$to"
        is Through -> "t$year"
    }

    companion object {
        /** A custom range inside the server's supported years; a missing end means that one day. */
        fun range(from: String, to: String): Range? {
            val start = parseDay(from) ?: return null
            val end = if (to.isBlank()) start else parseDay(to) ?: return null
            return if (start <= end) Range(start, end) else null
        }

        /** `yyyy-MM` from the tap-only month stepper. */
        fun month(value: String): Month? {
            val year = value.substringBefore('-').toIntOrNull()?.takeIf { it in 1900..2200 } ?: return null
            val month = value.substringAfter('-', "").toIntOrNull()?.takeIf { it in 1..12 } ?: return null
            return Month(year, month)
        }

        /** Only the month and range forms are saved by the card; anything else reads as no custom selection. */
        fun decodeCustom(saved: String): OverviewPeriod? = when {
            saved.startsWith("m") -> month(saved.drop(1))
            saved.startsWith("r") -> range(saved.drop(1).substringBefore(".."), saved.substringAfter("..", ""))
            else -> null
        }

        private fun parseDay(value: String): LocalDate? =
            runCatching { LocalDate.parse(value) }.getOrNull()?.takeIf { it.year in 1900..2200 }
    }
}

/** Short name of the period, used by the card title, the chips and every tile's accessibility label. */
internal fun overviewPeriodName(strings: UiStrings, period: OverviewPeriod): String = when (period) {
    OverviewPeriod.AllTime -> strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME)
    is OverviewPeriod.Year -> period.year.toString()
    is OverviewPeriod.Month -> "${strings.monthName(period.month)} ${period.year}"
    is OverviewPeriod.Range ->
        if (period.from == period.to) strings.date(period.from.toString())
        else "${strings.date(period.from.toString())} – ${strings.date(period.to.toString())}"
    is OverviewPeriod.Through -> strings.text(UiTextWorld.ATLAS_THROUGH, period.year.toString())
}
