package io.tripventory.compose

import io.tripventory.compose.explore.calendarWeeks
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CalendarGridTest {
    @Test
    fun monthStartsUnderItsWeekdayWithMondayFirst() {
        // 1 July 2026 is a Wednesday.
        val weeks = calendarWeeks(2026, 7)
        assertEquals(listOf(null, null, LocalDate(2026, 7, 1)), weeks.first().take(3))
        assertEquals(LocalDate(2026, 7, 31), weeks.last()[4])
        assertNull(weeks.last()[5])
        assertTrue(weeks.all { it.size == 7 })
    }

    @Test
    fun edgeMonthsNeedFourOrSixRows() {
        assertEquals(4, calendarWeeks(2027, 2).size) // starts on Monday, 28 days
        assertEquals(6, calendarWeeks(2026, 8).size) // starts on Saturday, 31 days
    }
}
