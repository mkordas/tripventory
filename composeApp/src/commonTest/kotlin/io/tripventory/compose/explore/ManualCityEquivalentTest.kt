package io.tripventory.compose.explore

import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.domain.CheckInDates
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ManualCityEquivalentTest {
    private val attraction = EntityDetailDto("attraction", "ATTRACTION", "Historic centre", "ACTIVE")
    private val mapped = ManualCityEquivalent.Mapped(
        CityEquivalentDto("city", "Town", "attraction", "Historic centre", historicalFromYear = 1950),
        attraction,
    )

    @Test
    fun exactTargetRespectsDateAndExplicitTownChoice() {
        val modern = CheckInDates("YEAR", "1960-01-01", "1960-12-31")
        val early = CheckInDates("YEAR", "1940-01-01", "1940-12-31")
        assertEquals(attraction, mapped.selectedAttraction(false, modern))
        assertEquals(attraction, mapped.selectedAttraction(false, CheckInDates("UNKNOWN", null, null)))
        assertNull(mapped.selectedAttraction(false, early))
        assertNull(mapped.selectedAttraction(true, modern))
        assertNull(mapped.selectedAttraction(false, null))
        assertTrue(mapped.canConfirm(false))
    }

    @Test
    fun failedOrPendingLookupNeverSilentlySelectsOriginalCity() {
        for (resolution in listOf(ManualCityEquivalent.Loading, ManualCityEquivalent.Unavailable)) {
            assertFalse(resolution.canConfirm(false))
            assertTrue(resolution.canConfirm(true))
            assertNull(resolution.selectedAttraction(false, CheckInDates("UNKNOWN", null, null)))
        }
        assertTrue(ManualCityEquivalent.None.canConfirm(false))
    }

    @Test
    fun onlyManualVisitsCanSkipAnOfflineSuggestion() {
        val offline = kotlinx.io.IOException("network unavailable")
        assertEquals(ManualCityEquivalent.None, cityLookupFailure(offline, allowOfflineCity = true))
        assertEquals(ManualCityEquivalent.Unavailable, cityLookupFailure(offline, allowOfflineCity = false))
        assertEquals(ManualCityEquivalent.None, cityLookupFailure(io.tripventory.compose.ApiCallException(503, "offline"), true))
        assertEquals(ManualCityEquivalent.Unavailable, cityLookupFailure(io.tripventory.compose.ApiCallException(403, "denied"), true))
        assertEquals(ManualCityEquivalent.Unavailable, cityLookupFailure(IllegalStateException("decode fault"), true))
        assertEquals(ManualCityEquivalent.Unavailable, cityLookupFailure(IllegalArgumentException("invalid response"), true))
    }
}
