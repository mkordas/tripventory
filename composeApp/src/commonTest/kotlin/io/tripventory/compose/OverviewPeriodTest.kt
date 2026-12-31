package io.tripventory.compose

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OverviewPeriodTest {
    @Test
    fun `a month covers its first to last day`() {
        val february = OverviewPeriod.Month(2024, 2)
        assertEquals(LocalDate(2024, 2, 1)..LocalDate(2024, 2, 29), february.days())
        assertNull(OverviewPeriod.Year(2024).days())
        assertNull(OverviewPeriod.AllTime.days())
    }

    @Test
    fun `saved custom selections round trip and reject anything else`() {
        val month = OverviewPeriod.Month(2023, 3)
        val range = OverviewPeriod.Range(LocalDate(2023, 3, 4), LocalDate(2023, 3, 9))
        assertEquals(month, OverviewPeriod.decodeCustom(month.encode()))
        assertEquals(range, OverviewPeriod.decodeCustom(range.encode()))
        assertNull(OverviewPeriod.decodeCustom(""))
        assertNull(OverviewPeriod.decodeCustom("y2023"))
        assertNull(OverviewPeriod.decodeCustom("m2023-13"))
    }

    @Test
    fun `a range needs ordered days and reads one day when the end is blank`() {
        assertEquals(OverviewPeriod.Range(LocalDate(2023, 3, 4), LocalDate(2023, 3, 4)), OverviewPeriod.range("2023-03-04", ""))
        assertNull(OverviewPeriod.range("2023-03-09", "2023-03-04"))
        assertNull(OverviewPeriod.range("", "2023-03-04"))
        assertNull(OverviewPeriod.range("1899-12-31", ""))
    }
}
