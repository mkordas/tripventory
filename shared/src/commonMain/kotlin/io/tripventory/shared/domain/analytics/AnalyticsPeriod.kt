package io.tripventory.shared.domain.analytics

import kotlinx.datetime.LocalDate
import kotlinx.datetime.plus
import io.tripventory.shared.domain.wrapped.WrappedRange

sealed class AnalyticsPeriod {
    abstract val key: String
    abstract fun range(): WrappedRange?

    data object Lifetime : AnalyticsPeriod() {
        override val key: String = "all"
        override fun range(): WrappedRange? = null
    }

    data class Year(val year: Int) : AnalyticsPeriod() {
        override val key: String = "y$year"
        override fun range(): WrappedRange =
            WrappedRange(LocalDate(year, 1, 1), LocalDate(year, 12, 31))
    }

    data class Month(val year: Int, val month: Int) : AnalyticsPeriod() {
        init {
            require(month in 1..12) { "month outside 1..12" }
        }

        override val key: String = "m$year-${month.toString().padStart(2, '0')}"
        override fun range(): WrappedRange {
            val first = LocalDate(year, month, 1)
            val last = if (month == 12) {
                LocalDate(year, 12, 31)
            } else {
                LocalDate(year, month + 1, 1).plus(-1, kotlinx.datetime.DateTimeUnit.DAY)
            }
            return WrappedRange(first, last)
        }
    }

    data class Range(val from: LocalDate, val to: LocalDate) : AnalyticsPeriod() {
        init {
            require(from <= to) { "range from after to" }
        }

        override val key: String = "r${from}..$to"
        override fun range(): WrappedRange = WrappedRange(from, to)
    }

    data class Through(
        val year: Int,
        val firstEvidenceYear: Int? = null,
    ) : AnalyticsPeriod() {
        override val key: String = "t$year"
        override fun range(): WrappedRange {
            val firstYear = minOf(firstEvidenceYear ?: year, year)
            return WrappedRange(LocalDate(firstYear, 1, 1), LocalDate(year, 12, 31))
        }
    }
}
