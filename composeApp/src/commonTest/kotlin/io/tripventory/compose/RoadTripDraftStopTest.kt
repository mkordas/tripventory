package io.tripventory.compose

import io.tripventory.compose.explore.ManualCityEquivalent
import io.tripventory.shared.api.CityEquivalentDto
import io.tripventory.shared.api.EntityDetailDto
import io.tripventory.shared.api.PlaceDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoadTripDraftStopTest {
    private val city = PlaceDto("city", "CITY", "Town", "ACTIVE")
    private val mapped = ManualCityEquivalent.Mapped(
        CityEquivalentDto("city", "Town", "attraction", "Historic centre", historicalFromYear = 1950),
        EntityDetailDto("attraction", "ATTRACTION", "Historic centre", "ACTIVE"),
    )

    @Test
    fun repeatedCitiesHaveIndependentChoicesAndRetainOriginalStopMetadata() {
        val first = RoadTripDraftStop(1, city, arrivalOn = "1960-01-02", note = "Stayed here", equivalent = mapped, defaultEquivalent = true)
        val second = RoadTripDraftStop(2, city, transit = true, departureOn = "1960-01-03", equivalent = mapped)
        val reordered = listOf(second.request("second", "1960-01-01"), first.request("first", "1960-01-01"))
        assertEquals(listOf("second", "first"), reordered.map { it.stopId })
        assertEquals(listOf("city", "attraction"), reordered.map { it.visitTargetId })
        assertEquals("1960-01-02", reordered[1].arrivalOn)
        assertEquals("Stayed here", reordered[1].note)
        assertEquals("1960-01-03", reordered[0].departureOn)
        assertEquals("city", first.copy(defaultEquivalent = false, visitTargetId = "city").selectedTarget("1960-01-01"))
    }

    @Test
    fun pendingAndFailedLookupsRequireExplicitTownUnlessTransit() {
        for (resolution in listOf(ManualCityEquivalent.Loading, ManualCityEquivalent.Unavailable)) {
            val stop = RoadTripDraftStop(1, city, equivalent = resolution, defaultEquivalent = true)
            assertFalse(stop.ready)
            assertTrue(stop.copy(defaultEquivalent = false, visitTargetId = "city").ready)
            assertTrue(stop.copy(transit = true).ready)
        }
    }

    @Test
    fun historicalStopUsesItsOwnDateAndOldTownNeverSilentlyUpgrades() {
        val stop = RoadTripDraftStop(1, city, arrivalOn = "1940-01-01", equivalent = mapped, defaultEquivalent = true)
        assertEquals("city", stop.selectedTarget("1960-01-01"))
        assertEquals("attraction", stop.copy(arrivalOn = null).selectedTarget("1960-01-01"))
        assertEquals("city", stop.copy(arrivalOn = null, defaultEquivalent = false).selectedTarget("1960-01-01"))
    }
}
