package io.tripventory.compose.explore

import io.tripventory.shared.domain.CheckInWhen
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CheckInPickerLogicTest {
    private val today = LocalDate(2026, 12, 11)
    private val monthName = { m: Int -> listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")[m - 1] }

    @Test fun nothingPickedIsSomeTimeInThePast() {
        assertEquals(CheckInWhen.Undated, WhenPick().toCheckInWhen())
        assertEquals("Past", pickSummary(WhenPick(), "Today", "Past", monthName))
    }

    @Test fun eachStepRefinesThePrecision() {
        assertEquals(CheckInWhen.Today, WhenPick().pickToday().toCheckInWhen())
        assertEquals(CheckInWhen.Year(2023), WhenPick().pickYear(2023).toCheckInWhen())
        assertEquals(CheckInWhen.Month(2023, 6), WhenPick().pickYear(2023).pickMonth(6).toCheckInWhen())
        assertEquals(CheckInWhen.ExactDate(LocalDate(2023, 6, 14)), WhenPick().pickYear(2023).pickMonth(6).pickDay(14).toCheckInWhen())
        assertEquals(
            CheckInWhen.Range(LocalDate(2023, 6, 14), LocalDate(2023, 6, 18)),
            WhenPick().pickYear(2023).pickMonth(6).pickDay(14).pickEnd(LocalDate(2023, 6, 18)).toCheckInWhen()
        )
    }

    @Test fun anEndNotAfterTheStartIsIgnored() {
        val pick = WhenPick().pickYear(2023).pickMonth(6).pickDay(14).pickEnd(LocalDate(2023, 6, 14))
        assertEquals(CheckInWhen.ExactDate(LocalDate(2023, 6, 14)), pick.toCheckInWhen())
    }

    @Test fun tappingAChosenValueAgainClearsItAndWhatFollowed() {
        val full = WhenPick().pickYear(2023).pickMonth(6).pickDay(14).pickEnd(LocalDate(2023, 6, 18))
        assertEquals(CheckInWhen.Month(2023, 6), full.pickDay(14).toCheckInWhen())
        assertEquals(CheckInWhen.Year(2023), full.pickMonth(6).toCheckInWhen())
        assertEquals(CheckInWhen.Undated, full.pickYear(2023).toCheckInWhen())
        assertEquals(CheckInWhen.Undated, WhenPick().pickToday().pickToday().toCheckInWhen())
        // A new year restarts the refinement; picking a year after Today drops Today.
        assertEquals(CheckInWhen.Year(2020), full.pickYear(2020).toCheckInWhen())
        assertEquals(CheckInWhen.Year(2020), WhenPick().pickToday().pickYear(2020).toCheckInWhen())
    }

    @Test fun futureMonthsAndDaysAreNotSelectable() {
        assertEquals(12, lastSelectableMonth(2025, today))
        assertEquals(12, lastSelectableMonth(2026, today))
        assertEquals(6, lastSelectableMonth(2026, LocalDate(2026, 6, 30)))
        assertEquals(11, lastSelectableDay(2026, 12, today))
        assertEquals(30, lastSelectableDay(2026, 11, today))
        assertEquals(29, daysInMonth(2024, 2))
        assertEquals(28, daysInMonth(2023, 2))
    }

    @Test fun recentYearsAndDecadesCoverEverythingWithoutOverlap() {
        val recent = recentYears(today)
        assertEquals((2019..2026).toList().reversed(), recent)
        val decades = earlierDecades(today)
        assertEquals(2010, decades.first())
        assertEquals(1900, decades.last())
        assertEquals((1900..1909).toList().reversed(), yearsOfDecade(1900, today))
        val allYears = recent + decades.flatMap { yearsOfDecade(it, today) }
        assertEquals((1900..today.year).toList().reversed(), allYears)
        assertEquals((2010..2018).toList().reversed(), yearsOfDecade(2010, today))
        assertEquals((2000..2009).toList().reversed(), yearsOfDecade(2000, today))
        assertTrue(recent.none { it in yearsOfDecade(2010, today) })
    }

    @Test fun endGridShowsOnlyLaterNonFutureDaysAndCanStepIntoTheNextMonth() {
        val start = LocalDate(2023, 6, 28)
        assertEquals(listOf(29, 30), endDays(start, 0, today).map { it.dayOfMonth })
        assertTrue(canShowNextEndMonth(start, 0, today))
        assertEquals((1..31).toList(), endDays(start, 1, today).map { it.dayOfMonth })
        assertEquals(LocalDate(2023, 7, 1), endMonthStart(start, 1))
        // Cannot step past the current month.
        assertFalse(canShowNextEndMonth(LocalDate(2026, 12, 1), 0, today))
        assertEquals((2..11).toList(), endDays(LocalDate(2026, 12, 1), 0, today).map { it.dayOfMonth })
    }

    @Test fun summaryReadsNaturally() {
        val base = WhenPick().pickYear(2023)
        assertEquals("2023", pickSummary(base, "Today", "Past", monthName))
        assertEquals("Jun 2023", pickSummary(base.pickMonth(6), "Today", "Past", monthName))
        assertEquals("14 Jun 2023", pickSummary(base.pickMonth(6).pickDay(14), "Today", "Past", monthName))
        assertEquals("14–18 Jun 2023", pickSummary(base.pickMonth(6).pickDay(14).pickEnd(LocalDate(2023, 6, 18)), "Today", "Past", monthName))
        assertEquals("28 Jun – 2 Jul 2023", pickSummary(base.pickMonth(6).pickDay(28).pickEnd(LocalDate(2023, 7, 2)), "Today", "Past", monthName))
        assertEquals("28 Dec 2023 – 2 Jan 2024", pickSummary(base.pickMonth(12).pickDay(28).pickEnd(LocalDate(2024, 1, 2)), "Today", "Past", monthName))
        assertEquals("Today", pickSummary(WhenPick().pickToday(), "Today", "Past", monthName))
    }
}
