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

    @Test
    fun expiredQuotesAndStaleCacheNeverLookFresh() {
        val now = kotlin.time.Instant.parse("2026-12-24T12:00:00Z")
        val row = io.tripventory.shared.countryprofile.FxRateRowDto("ISK", "PLN", "2026-12-23", 0.032686)
        assertEquals(36L, quoteAge(row, false, now))
        assertEquals(73L, quoteAge(row, true, now))
        assertEquals(252L, quoteAge(row.copy(date = "2026-12-14"), false, now))
        assertEquals(Long.MAX_VALUE, quoteAge(row.copy(date = "invalid"), false, now))
    }
}
