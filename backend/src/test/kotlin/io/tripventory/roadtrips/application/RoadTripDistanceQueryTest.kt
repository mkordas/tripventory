package io.tripventory.roadtrips.application

import io.tripventory.common.UserTimelineLock
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.shared.api.RoadTripDistanceMethodology
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Instant
import java.util.UUID

class RoadTripDistanceQueryTest {
    private val userId = UUID.randomUUID()
    private val tripId = UUID.randomUUID()
    private val repository = mock(RoadTripRepository::class.java)
    private val countries = mock(CountryCatalogService::class.java)
    private val service = RoadTripService(repository, mock(UserTimelineLock::class.java), countries)

    @Test
    fun `historical trip list skips GPS distance even with track stats`() {
        stubTrip("HISTORICAL_CITIES", 2L)
        `when`(repository.listTripIds(userId)).thenReturn(listOf(tripId))
        `when`(countries.firstTimeCountriesByTrip(userId, "en")).thenReturn(emptyMap())

        assertNull(service.list(userId).single().distanceKm)

        verify(repository, never()).findGpsDistanceKm(userId, tripId)
    }

    @Test
    fun `GPS trip without two points keeps unknown distance without querying it`() {
        stubTrip("GPS_RECORDING", 1L)

        assertNull(service.get(userId, tripId, includePoints = false).distanceKm)

        verify(repository, never()).findGpsDistanceKm(userId, tripId)
    }

    @Test
    fun `GPS trip with two points reads its actual distance`() {
        stubTrip("GPS_RECORDING", 2L)
        `when`(repository.findGpsDistanceKm(userId, tripId)).thenReturn(12.5)

        assertEquals(12.5, requireNotNull(service.get(userId, tripId, includePoints = false).distanceKm), 0.0)

        verify(repository).findGpsDistanceKm(userId, tripId)
    }

    @Test
    fun `unordered historical story never invents route distance`() {
        stubTrip("HISTORICAL_CITIES", 2L, "UNORDERED")
        stubTwoStops()

        val details = service.get(userId, tripId, includePoints = false)
        assertNull(details.distanceKm)
        assertEquals(RoadTripDistanceMethodology.UNAVAILABLE, details.distanceMethodology)
        verify(repository, never()).findGpsDistanceKm(userId, tripId)
        verify(repository, never()).findStraightLineKm(userId, tripId, 2)
    }

    @Test
    fun `ordered historical story keeps estimated route distance without GPS query`() {
        stubTrip("HISTORICAL_CITIES", 2L)
        stubTwoStops()
        `when`(repository.findStraightLineKm(userId, tripId, 2)).thenReturn(12.5)

        val details = service.get(userId, tripId, includePoints = false)
        assertEquals(12.5, requireNotNull(details.distanceKm), 0.0)
        assertEquals(RoadTripDistanceMethodology.HAVERSINE, details.distanceMethodology)
        verify(repository, never()).findGpsDistanceKm(userId, tripId)
        verify(repository).findStraightLineKm(userId, tripId, 2)
    }

    private fun stubTwoStops() {
        val stops = (1..2).map { ordinal ->
            RoadTripCityStop(UUID.randomUUID(), ordinal, UUID.randomUUID(), "City $ordinal", null, null, null, emptyList())
        }
        `when`(repository.findCityStops(userId, tripId, "en", "en")).thenReturn(stops)
    }

    private fun stubTrip(captureMode: String, points: Long, orderMode: String = "ORDERED") {
        `when`(repository.findTrip(userId, tripId)).thenReturn(
            RoadTripRow(
                tripId, UUID.randomUUID(), "Trip", captureMode, "CAR", "COMPLETED",
                null, null, null, null, null, null, null, null, 0L, Instant.EPOCH, true, orderMode = orderMode
            )
        )
        `when`(repository.findCityStops(userId, tripId, "en", "en")).thenReturn(emptyList())
        `when`(repository.findTrackStats(userId, tripId)).thenReturn(points to points)
    }
}
