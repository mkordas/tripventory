package io.tripventory.compose.explore.lens

import io.tripventory.compose.explore.ExploreStoreSnapshot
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
        val ordered = plannedTrips(past + plans)
        assertEquals(listOf("a", "b", "c"), ordered.map { it.id })
        assertEquals("a", selectPlannedTrip(ordered, null, null)?.id)
        assertEquals("c", selectPlannedTrip(ordered, null, "c")?.id)
        assertEquals("b", selectPlannedTrip(ordered, "b", "c")?.id)
        assertNull(selectPlannedTrip(ordered, "missing", "c"))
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
    fun scheduledAirportMustBeUniqueActiveAndNeverAnHistoricalSubstitute() {
        val active = AirportSnapshotEntryDto("active", "CDG", name = "Paris", lifecycleStatus = "ACTIVE")
        val closed = active.copy(geoEntityId = "closed", lifecycleStatus = "CLOSED")
        assertEquals(active, plannedTripAirport(listOf(closed, active), "cdg"))
        assertNull(plannedTripAirport(listOf(closed), "CDG"))
        assertNull(plannedTripAirport(listOf(active, active.copy(geoEntityId = "other")), "CDG"))
        assertNull(plannedTripAirport(listOf(active), null))
    }

    @Test
    fun mapFrameContainsTrueSourceRadiusAndRecordedAntimeridianArcWithoutInventedStopsRoute() {
        val source = GeoPoint(48.9, 2.5)
        val airport = TripSearch(TripArea.AIRPORT, listOf(source))
        val frame = tripMapFramePoints(airport, recordedTripMapPoints(airport), emptyList())
        assertEquals(source, frame.first())
        assertEquals(5, frame.size)
        assertTrue(frame.drop(1).all { kotlin.math.abs(Geodesic.distanceMeters(source, it) - 50_000.0) < 1.0 })
        val stops = TripSearch(TripArea.STOPS, listOf(source, GeoPoint(50.0, 8.5)))
        assertTrue(recordedTripMapPoints(stops).isEmpty())
        assertEquals(10, tripMapFramePoints(stops, emptyList(), emptyList()).size)

        val recorded = TripSearch(TripArea.TRACK, listOf(GeoPoint(0.0, 179.0), GeoPoint(0.0, -179.0)))
        val sampled = recordedTripMapPoints(recorded)
        assertEquals(recorded.points.first(), sampled.first())
        assertEquals(recorded.points.last(), sampled.last())
        assertTrue(sampled.size > 2)
        assertTrue(sampled.all { kotlin.math.abs(it.lon) >= 179.0 - 1e-6 })
        val trackFrame = GeoBounds.fromPoints(tripMapFramePoints(recorded, sampled, emptyList()))
        assertTrue(trackFrame.crossesAntimeridian)
        val tiny = TripSearch(TripArea.TRACK, listOf(source, GeoPoint(source.lat, source.lon + 1e-8)))
        assertEquals(tiny.points, recordedTripMapPoints(tiny))
    }

    @Test
    fun clusteredMapUsesMatchedSerialComponentWithoutChangingCanonicalIdentity() {
        val component = GeoPoint(48.0, 2.0)
        val serial = ExplorePlace("serial", "Serial", 0.0, 0.0, null, null, null, 1, emptyList(), emptyList(),
            null, 1, listOf(component), AutoVisitMode.OFF)
        val neighbour = serial.copy(id = "nearby", componentCount = 0, componentPoints = emptyList(),
            lat = component.lat, lon = component.lon + 0.00001)
        val original = ExploreIndex(listOf(serial, neighbour))
        val hits = listOf(Hit("serial", 0.0, 0.0, component), Hit("nearby", 1.0, 90.0, neighbour.primaryPoint!!))
        val map = tripMapIndex(original, hits)
        assertEquals(component, map.anchorFor("serial"))
        assertEquals(GeoPoint(0.0, 0.0), original.anchorFor("serial"))
        val nodes = map.nodes(ExploreQuery(), ExploreState(), 8)
        val cluster = nodes.single() as MapNode.Cluster
        assertEquals(setOf("serial", "nearby"), cluster.memberIds.toSet())
        assertEquals(2, cluster.total)
        val counted = cluster.copy(been = 1, want = 1)
        val known = ExploreStoreSnapshot("test", serverRevision = "1")
        assertTrue(tripMapClusterHistoryKnown(counted, known))
        assertEquals(counted, tripMapHistorySafeNodes(listOf(counted), known).single())
        val uncertain = known.copy(uncertainPlaces = setOf("nearby"))
        assertFalse(tripMapClusterHistoryKnown(counted, uncertain))
        assertEquals(counted.copy(been = 0, want = 0), tripMapHistorySafeNodes(listOf(counted), uncertain).single())
        assertFalse(tripMapClusterHistoryKnown(counted, known.copy(serverRevision = null)))
        assertFalse(tripMapClusterHistoryKnown(counted, known.copy(state = ExploreState(isPartial = true))))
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
