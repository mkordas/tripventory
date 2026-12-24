package io.tripventory.compose.countryprofile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CountryClockDifferenceTest {
    @Test
    fun travelTimeDifferenceUsesActualOffsetsIncludingHalfHours() {
        assertEquals("+4:30", countryClockDifference("UTC+05:30", 3600))
        assertEquals("+3:30", countryClockDifference("UTC+05:30", 7200))
        assertEquals("−2:00", countryClockDifference("UTC", 7200))
        assertEquals("+0:00", countryClockDifference("UTC+01:00", 3600))
        assertNull(countryClockDifference("UNKNOWN", 0))
    }
}
