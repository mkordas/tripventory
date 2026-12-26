package io.tripventory.compose.explore.lens

import io.tripventory.shared.api.*
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.*
import kotlin.test.*

class ExploreNextTripTest {
    @Test
    fun onlyPlannedSegmentsInDepartureOrderWithStableTies() {
        fun flight(id: String, date: String, status: String = "PLANNED") =
            SavedFlightOption(id, "LH1363", "KRK → FRA", status, departureZone = "UTC", arrivalZone = "UTC",
                scheduledDepartureLocal = date, destinationIata = "FRA")
        val past = listOf(flight("old", "2020-05-01", "COMPLETED"), flight("cancel", "2020-05-02", "CANCELLED"))
        assertTrue(plannedTrips(past).isEmpty())
        val plans = listOf(flight("c", "2027-01-02T10:00"), flight("b", "2027-01-01T10:00"), flight("a", "2027-01-01T10:00"))
        assertEquals(listOf("a", "b", "c"), plannedTrips(past + plans).map { it.id })
    }

    @Test
    fun onlyRecordedGeometryConnectsStopsAndOverlappingRadiiCountOnce() {
        fun place(id: String, lon: Double, lat: Double = 0.0) = ExplorePlace(
            id, id, lat, lon, null, null, null, 1, emptyList(), emptyList(), null, 0, emptyList(), AutoVisitMode.OFF,
        )
        val index = ExploreIndex(listOf(place("near", 0.01), place("middle", 1.0), place("off", 1.0, 0.05)))
        val stops = listOf(GeoPoint(0.0, 0.0), GeoPoint(0.0, 0.02), GeoPoint(0.0, 2.0))
        for (track in listOf(emptyList(), stops.take(1), listOf(stops.first(), stops.first()), stops + GeoPoint(91.0, 0.0))) {
            val search = roadSearch(track, stops)
            assertEquals(TripArea.STOPS, search.area)
            assertEquals(listOf("near"), search.hits(index).map { it.placeId })
        }
        val recorded = roadSearch(stops, emptyList())
        assertEquals(TripArea.TRACK, recorded.area)
        assertEquals(setOf("near", "middle"), recorded.hits(index).map { it.placeId }.toSet())
        assertEquals(listOf("near"), TripSearch(TripArea.AIRPORT, stops.take(1)).hits(index).map { it.placeId })
    }

    @Test
    fun countOnlyNewCompletionsForThisPlaceAndNoAssumedSides() {
        val place = PlaceImpactPlaceDto("a", false, emptyList(), emptyList(), false)
        val gain = PlaceImpactSetProgressDto("set", null, 1, 2, 3, 3)
        val result = PlaceImpactDto(listOf(place), PlaceImpactTravelPointsDto(0, 0, null, null, null, false),
            listOf(gain, gain.copy(collectionId = "other", total = 4), gain.copy(collectionId = "done", beforeCollected = 3)),
            emptyList(), emptyList())
        assertEquals(1, finishingSets(result, "a"))
        assertEquals(0, finishingSets(result.copy(setProgress = emptyList()), "a"))
        assertNull(finishingSets(result, "b"))
        assertNull(finishingSets(result.copy(places = listOf(place.copy(requiresCountrySide = true))), "a"))
        assertNull(finishingSets(result.copy(places = listOf(place, place.copy(placeId = "b"))), "a"))
        assertNull(finishingSets(result.copy(setProgress = listOf(gain.copy(total = null))), "a"))
        assertNull(finishingSets(null, "a"))
    }
}
