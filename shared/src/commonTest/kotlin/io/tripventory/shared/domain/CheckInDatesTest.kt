package io.tripventory.shared.domain

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CheckInDatesTest {
    private val today = LocalDate(2026, 12, 10)

    @Test fun todayIsExactDay() = assertEquals(CheckInDates("EXACT_DAY", "2026-12-10", "2026-12-10"), CheckInDates.resolve(CheckInWhen.Today, today))

    @Test fun futureExactDateIsRejected() = assertNull(CheckInDates.resolve(CheckInWhen.ExactDate(LocalDate(2026, 12, 11)), today))

    @Test fun rangeMustBeOrderedAndNotFuture() {
        assertEquals(CheckInDates("DATE_RANGE", "2026-01-02", "2026-01-05"), CheckInDates.resolve(CheckInWhen.Range(LocalDate(2026, 1, 2), LocalDate(2026, 1, 5)), today))
        assertNull(CheckInDates.resolve(CheckInWhen.Range(LocalDate(2026, 1, 5), LocalDate(2026, 1, 2)), today))
        assertNull(CheckInDates.resolve(CheckInWhen.Range(LocalDate(2026, 12, 1), LocalDate(2026, 12, 20)), today))
    }

    @Test fun monthCoversWholeMonthIncludingLeapFebruary() {
        assertEquals(CheckInDates("MONTH", "2024-02-01", "2024-02-29"), CheckInDates.resolve(CheckInWhen.Month(2024, 2), today))
        assertEquals(CheckInDates("MONTH", "2025-12-01", "2025-12-31"), CheckInDates.resolve(CheckInWhen.Month(2025, 12), today))
        assertNull(CheckInDates.resolve(CheckInWhen.Month(2027, 1), today))
        assertNull(CheckInDates.resolve(CheckInWhen.Month(2025, 13), today))
    }

    @Test fun yearCoversWholeYear() {
        assertEquals(CheckInDates("YEAR", "2019-01-01", "2019-12-31"), CheckInDates.resolve(CheckInWhen.Year(2019), today))
        assertNull(CheckInDates.resolve(CheckInWhen.Year(2027), today))
    }

    @Test fun undatedHasNoDates() = assertEquals(CheckInDates("UNKNOWN", null, null), CheckInDates.resolve(CheckInWhen.Undated, today))
}
