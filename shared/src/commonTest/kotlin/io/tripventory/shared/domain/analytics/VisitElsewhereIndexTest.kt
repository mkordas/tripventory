package io.tripventory.shared.domain.analytics

import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class VisitElsewhereIndexTest {
    @Test
    fun indexedWitnessMatchesOpenIntervalScanAcrossCountriesAndOverlappingHistory() {
        val random = Random(31)
        fun day(d: Int) = LocalDate(2024, 1, d)
        val countries = (1..18).map { "country-$it" }
        val rows = List(1_200) { n ->
            val start = random.nextInt(1, 31)
            val end = random.nextInt(start, 32)
            AnalyticsEvidence(countries[n % countries.size], AnalyticsKind.COUNTRY,
                if (n % 31 == 0) null else WrappedSpan(day(start), day(end)), n % 7 != 0,
                AnalyticsSource(AnalyticsKind.COUNTRY, "synthetic-$n"))
        }
        val exact = rows.filter { it.exactDays && it.span != null }
        val index = VisitElsewhereIndex(rows.shuffled(random))
        for (country in countries + "unseen") for (from in 1..30) for (to in from + 1..31) {
            val expected = exact.any { it.entityId != country && it.span!!.start > day(from) &&
                it.span.start < day(to) && it.span.end < day(to) }
            assertEquals(expected, index.between(country, day(from), day(to)), "$country $from..$to")
        }
    }

    @Test
    fun ignoresSameCountryAndSharedDaysEvenWhenTheyHaveEarliestEnds() {
        fun at(country: String, start: Int, end: Int = start, exact: Boolean = true) = AnalyticsEvidence(country,
            AnalyticsKind.COUNTRY, WrappedSpan(LocalDate(2024, 1, start), LocalDate(2024, 1, end)), exact,
            AnalyticsSource(AnalyticsKind.COUNTRY, "$country-$start-$end"))
        fun query(rows: List<AnalyticsEvidence>) = VisitElsewhereIndex(rows).between("ES", LocalDate(2024, 1, 1), LocalDate(2024, 1, 5))
        assertEquals(false, query(listOf(at("ES", 2), at("FR", 1), at("FR", 3, 5), at("PT", 4, exact = false))))
        assertEquals(true, query(listOf(at("ES", 2), at("ES", 3), at("FR", 3, 4), at("PT", 2, 20))))
        // Defensive malformed reversed interval beginning outside the gap must not pass.
        assertEquals(false, query(listOf(at("ES", 2), at("FR", 8, 2))))
        assertEquals(true, query(listOf(at("FR", 8, 2), at("PT", 3, 4))))
    }
}
