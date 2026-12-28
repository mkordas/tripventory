package io.tripventory.compose

import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.TripUniqueItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoadTripUniqueContributionTest {
    @Test
    fun `card stays hidden when the trip added nothing unique`() {
        val empty = TripUniqueContributionDto("trip")
        assertTrue(empty.countries.isEmpty() && empty.cities.isEmpty())
        val filled = TripUniqueContributionDto(
            tripId = "trip",
            countries = listOf(TripUniqueItemDto("fr", "France", "s1", "Paris")),
            cities = listOf(TripUniqueItemDto("paris", "Paris", "s1", "Paris")),
        )
        assertFalse(filled.countries.isEmpty() && filled.cities.isEmpty())
        assertEquals("Only this trip", UiStrings(UiLanguages.fromTag("en")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP))
        assertEquals("Tylko ta podróż", UiStrings(UiLanguages.fromTag("pl")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP))
        assertEquals("From Paris", UiStrings(UiLanguages.fromTag("en")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP_FROM, "Paris"))
    }
}
