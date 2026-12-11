package io.tripventory.compose

import io.tripventory.compose.explore.lastSelectableDay
import io.tripventory.compose.explore.lastSelectableMonth
import io.tripventory.compose.explore.recentYears
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class StepDateFieldsTest {
    private val today = LocalDate(2026, 12, 11)

    @Test fun pastOnlyFieldsStopAtToday() {
        assertEquals(today, latestSelectable(today, allowFuture = false))
        assertEquals(2026, recentYears(latestSelectable(today, false)).first())
    }

    @Test fun flightFieldsReachSeveralYearsAhead() {
        val limit = latestSelectable(today, allowFuture = true)
        assertEquals(LocalDate(2029, 12, 31), limit)
        assertEquals(2029, recentYears(limit).first())
        assertEquals(12, lastSelectableMonth(2027, limit))
        assertEquals(30, lastSelectableDay(2027, 6, limit))
        assertEquals(31, lastSelectableDay(2029, 12, limit))
    }
}
