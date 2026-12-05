package io.tripventory.dashboard.application

import io.tripventory.aviation.application.FlightStatisticsRecord
import io.tripventory.aviation.application.FlightStatisticsRepository
import io.tripventory.aviation.application.FlightStatisticsService
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.countries.application.VisitedCountryCounter
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.GeoCoordinate
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

class DashboardSummaryServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
    private val fraId = UUID.fromString("30000000-0000-4000-8000-000000000002")
    private val cdgId = UUID.fromString("30000000-0000-4000-8000-000000000003")
    private val krk = GeoCoordinate(50.0777, 19.7848)
    private val fra = GeoCoordinate(50.0379, 8.5622)
    private val cdg = GeoCoordinate(49.0097, 2.5479)

    @Test
    fun `empty account history returns clean zeros and non-partial state`() {
        val clock = Clock.fixed(Instant.parse("2027-06-15T12:00:00Z"), ZoneOffset.UTC)
        val service = createService(
            flights = emptyList(),
            visitedCountries = 0,
            visitedPlaces = 0,
            roadTrips = DashboardRoadTripSummary(0, 0, 0, 0.0),
            clock = clock
        )

        val summary = service.summary(userId)

        assertEquals(2027, summary.referenceYear)
        assertEquals("UTC", summary.timeZoneId)
        assertEquals(0, summary.totalFlights)
        assertEquals(0, summary.completedFlights)
        assertEquals(0, summary.plannedFlights)
        assertEquals(0, summary.unconfirmedFlights)
        assertEquals(0, summary.cancelledFlights)
        assertEquals(0.0, summary.airDistanceThisYearKm, 1e-6)
        assertEquals(0.0, summary.airDistanceAllTimeKm, 1e-6)
        assertEquals(0, summary.flightsMissingDistanceThisYear)
        assertEquals(0, summary.flightsMissingDistance)
        assertFalse(summary.partialAirDistance)
        assertEquals(0, summary.visitedPlaces)
        assertEquals(0, summary.visitedCountries)
        assertEquals(0, summary.totalRoadTrips)
        assertEquals(0, summary.completedRoadTrips)
        assertEquals(0, summary.activeRecordings)
        assertEquals(0.0, summary.gpsRecordedRoadDistanceKm, 1e-6)
    }

    @Test
    fun `separates current-year and all-time air distance across timezone boundary and lifecycle states`() {
        val krkFraKm = FlightDistanceCalculator.greatCircleKm(krk, fra)
        val krkCdgKm = FlightDistanceCalculator.greatCircleKm(krk, cdg)
        val fraCdgKm = FlightDistanceCalculator.greatCircleKm(fra, cdg)

        val flights = listOf(
            // Boundary flight: 2026-12-31T23:30:00Z -> 2026 in UTC, 2027 in Europe/Warsaw
            flightRecord(
                status = FlightStatus.COMPLETED,
                scheduledDeparture = Instant.parse("2026-12-31T23:30:00Z"),
                actualDeparture = Instant.parse("2026-12-31T23:30:00Z")
            ),
            // Delayed across midnight into 2027: actual departure controls year attribution
            flightRecord(
                status = FlightStatus.COMPLETED,
                scheduledDeparture = Instant.parse("2026-12-31T23:50:00Z"),
                actualDeparture = Instant.parse("2027-01-01T00:15:00Z"),
                originId = fraId,
                origin = fra,
                scheduledDestId = cdgId,
                scheduledDest = cdg
            ),
            // Diverted in 2027: uses actual destination CDG instead of scheduled FRA
            flightRecord(
                status = FlightStatus.DIVERTED,
                scheduledDeparture = Instant.parse("2027-05-10T08:00:00Z"),
                actualDeparture = Instant.parse("2027-05-10T08:10:00Z"),
                actualDestId = cdgId,
                actualDest = cdg
            ),
            // Missing coordinates in prior year: increments all-time missing count only
            flightRecord(
                status = FlightStatus.COMPLETED,
                scheduledDeparture = Instant.parse("2025-04-01T10:00:00Z"),
                actualDeparture = Instant.parse("2025-04-01T10:05:00Z"),
                scheduledDest = null
            ),
            // Non-flown statuses: excluded from air distance
            flightRecord(
                status = FlightStatus.PLANNED,
                scheduledDeparture = Instant.parse("2027-08-01T10:00:00Z")
            ),
            flightRecord(
                status = FlightStatus.UNCONFIRMED,
                scheduledDeparture = Instant.parse("2027-09-01T10:00:00Z")
            ),
            flightRecord(
                status = FlightStatus.CANCELLED,
                scheduledDeparture = Instant.parse("2027-10-01T10:00:00Z")
            )
        )

        val clock = Clock.fixed(Instant.parse("2027-06-15T12:00:00Z"), ZoneOffset.UTC)
        val service = createService(
            flights = flights,
            visitedCountries = 4,
            visitedPlaces = 9,
            roadTrips = DashboardRoadTripSummary(
                totalRoadTrips = 3,
                completedRoadTrips = 2,
                activeRecordings = 1,
                gpsRecordedRoadDistanceKm = 42.5
            ),
            clock = clock
        )

        val utc2027 = service.summary(userId, requestedTimeZone = "UTC")
        assertEquals(2027, utc2027.referenceYear)
        assertEquals("UTC", utc2027.timeZoneId)
        assertEquals(7, utc2027.totalFlights)
        assertEquals(4, utc2027.completedFlights)
        assertEquals(1, utc2027.plannedFlights)
        assertEquals(1, utc2027.unconfirmedFlights)
        assertEquals(1, utc2027.cancelledFlights)
        assertEquals(fraCdgKm + krkCdgKm, utc2027.airDistanceThisYearKm, 0.01)
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm, utc2027.airDistanceAllTimeKm, 0.01)
        assertEquals(0, utc2027.flightsMissingDistanceThisYear)
        assertEquals(1, utc2027.flightsMissingDistance)
        assertTrue(utc2027.partialAirDistance)
        assertEquals(9, utc2027.visitedPlaces)
        assertEquals(4, utc2027.visitedCountries)
        assertEquals(3, utc2027.totalRoadTrips)
        assertEquals(2, utc2027.completedRoadTrips)
        assertEquals(1, utc2027.activeRecordings)
        assertEquals(42.5, utc2027.gpsRecordedRoadDistanceKm, 1e-6)

        // In Europe/Warsaw, 2026-12-31T23:30:00Z is 2027-01-01T00:30:00+01:00 -> included in 2027!
        val warsaw2027 = service.summary(userId, requestedTimeZone = "Europe/Warsaw")
        assertEquals(2027, warsaw2027.referenceYear)
        assertEquals("Europe/Warsaw", warsaw2027.timeZoneId)
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm, warsaw2027.airDistanceThisYearKm, 0.01)
        assertEquals(krkFraKm + fraCdgKm + krkCdgKm, warsaw2027.airDistanceAllTimeKm, 0.01)

        // Querying 2025 surfaces the missing coordinate in flightsMissingDistanceThisYear
        val utc2025 = service.summary(userId, requestedTimeZone = "UTC", requestedYear = 2025)
        assertEquals(2025, utc2025.referenceYear)
        assertEquals(0.0, utc2025.airDistanceThisYearKm, 1e-6)
        assertEquals(1, utc2025.flightsMissingDistanceThisYear)
        assertEquals(1, utc2025.flightsMissingDistance)
    }

    @Test
    fun `rejects invalid timezone or out-of-range year`() {
        val service = createService(
            flights = emptyList(),
            visitedCountries = 0,
            visitedPlaces = 0,
            roadTrips = DashboardRoadTripSummary(0, 0, 0, 0.0),
            clock = Clock.fixed(Instant.parse("2027-06-15T12:00:00Z"), ZoneOffset.UTC)
        )

        assertThrows(IllegalArgumentException::class.java) {
            service.summary(userId, requestedTimeZone = "Mars/Olympus_Mons")
        }
        assertThrows(IllegalArgumentException::class.java) {
            service.summary(userId, requestedYear = 1800)
        }
    }

    private fun createService(
        flights: List<FlightStatisticsRecord>,
        visitedCountries: Int,
        visitedPlaces: Int,
        roadTrips: DashboardRoadTripSummary,
        clock: Clock
    ): DashboardSummaryService {
        val flightRepo = FlightStatisticsRepository { flights }
        val flightStats = FlightStatisticsService(flightRepo, clock)
        val countryCounter = VisitedCountryCounter { visitedCountries }
        val dashboardRepo = object : DashboardSummaryRepository {
            override fun findRoadTripSummary(userId: UUID): DashboardRoadTripSummary = roadTrips
            override fun findVisitedPlaceCount(userId: UUID): Int = visitedPlaces
        }
        return DashboardSummaryService(flightStats, countryCounter, dashboardRepo)
    }

    private fun flightRecord(
        status: FlightStatus,
        scheduledDeparture: Instant,
        actualDeparture: Instant? = null,
        originId: UUID = krkId,
        origin: GeoCoordinate? = krk,
        scheduledDestId: UUID = fraId,
        scheduledDest: GeoCoordinate? = fra,
        actualDestId: UUID? = null,
        actualDest: GeoCoordinate? = null
    ) = FlightStatisticsRecord(
        activityId = UUID.randomUUID(),
        status = status,
        scheduledDepartureAt = scheduledDeparture,
        actualDepartureAt = actualDeparture,
        originAirportId = originId,
        originLatitude = origin?.latitude,
        originLongitude = origin?.longitude,
        scheduledDestinationAirportId = scheduledDestId,
        scheduledDestinationLatitude = scheduledDest?.latitude,
        scheduledDestinationLongitude = scheduledDest?.longitude,
        actualDestinationAirportId = actualDestId,
        actualDestinationLatitude = actualDest?.latitude,
        actualDestinationLongitude = actualDest?.longitude
    )
}
