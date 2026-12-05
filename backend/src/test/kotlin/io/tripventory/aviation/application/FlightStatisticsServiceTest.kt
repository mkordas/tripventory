package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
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

class FlightStatisticsServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val krkId = UUID.fromString("30000000-0000-4000-8000-000000000001")
    private val fraId = UUID.fromString("30000000-0000-4000-8000-000000000002")
    private val cdgId = UUID.fromString("30000000-0000-4000-8000-000000000003")
    private val krk = GeoCoordinate(50.0777, 19.7848)
    private val fra = GeoCoordinate(50.0379, 8.5622)
    private val cdg = GeoCoordinate(49.0097, 2.5479)

    @Test
    fun `year boundary flight is attributed according to requested IANA timezone`() {
        // 2026-12-31T23:30:00Z is 2026 in UTC and America/New_York, but 2027-01-01T00:30:00+01:00 in Europe/Warsaw.
        val boundaryFlight = record(
            status = FlightStatus.COMPLETED,
            scheduledDeparture = Instant.parse("2026-12-31T23:30:00Z"),
            actualDeparture = Instant.parse("2026-12-31T23:30:00Z")
        )
        val clock = Clock.fixed(Instant.parse("2026-12-31T23:45:00Z"), ZoneOffset.UTC)
        val service = FlightStatisticsService(FakeRepo(listOf(boundaryFlight)), clock)

        val utcStats = service.summarize(userId, requestedTimeZone = "UTC")
        assertEquals(2026, utcStats.referenceYear)
        assertEquals("UTC", utcStats.timeZoneId)
        assertEquals(1, utcStats.currentYear.completedFlightCount)
        assertEquals(1, utcStats.allTime.completedFlightCount)

        val warsawStats = service.summarize(userId, requestedTimeZone = "Europe/Warsaw")
        assertEquals(2027, warsawStats.referenceYear)
        assertEquals("Europe/Warsaw", warsawStats.timeZoneId)
        assertEquals(1, warsawStats.currentYear.completedFlightCount)

        // Querying year 2026 in Europe/Warsaw excludes that flight because it departed in 2027 local time.
        val warsaw2026 = service.summarize(userId, requestedTimeZone = "Europe/Warsaw", requestedYear = 2026)
        assertEquals(0, warsaw2026.currentYear.completedFlightCount)
        assertEquals(1, warsaw2026.allTime.completedFlightCount)

        val newYork2026 = service.summarize(userId, requestedTimeZone = "America/New_York", requestedYear = 2026)
        assertEquals(1, newYork2026.currentYear.completedFlightCount)
    }

    @Test
    fun `actual departure overrides scheduled departure when flight is delayed across midnight into new year`() {
        val delayedAcrossNewYear = record(
            status = FlightStatus.COMPLETED,
            scheduledDeparture = Instant.parse("2026-12-31T23:50:00Z"),
            actualDeparture = Instant.parse("2027-01-01T00:20:00Z")
        )
        val clock = Clock.fixed(Instant.parse("2027-03-10T10:00:00Z"), ZoneOffset.UTC)
        val service = FlightStatisticsService(FakeRepo(listOf(delayedAcrossNewYear)), clock)

        val stats2027 = service.summarize(userId, requestedTimeZone = "UTC", requestedYear = 2027)
        assertEquals(1, stats2027.currentYear.completedFlightCount)

        val stats2026 = service.summarize(userId, requestedTimeZone = "UTC", requestedYear = 2026)
        assertEquals(0, stats2026.currentYear.completedFlightCount)
        assertEquals(1, stats2026.allTime.completedFlightCount)
    }

    @Test
    fun `leap year flights on February 29 are attributed to their exact calendar year`() {
        val leap2024 = record(
            status = FlightStatus.COMPLETED,
            scheduledDeparture = Instant.parse("2024-02-29T12:00:00Z"),
            actualDeparture = Instant.parse("2024-02-29T12:05:00Z")
        )
        val leap2028 = record(
            status = FlightStatus.PLANNED,
            scheduledDeparture = Instant.parse("2028-02-29T18:00:00Z"),
            actualDeparture = null
        )
        val clock = Clock.fixed(Instant.parse("2024-02-29T20:00:00Z"), ZoneOffset.UTC)
        val service = FlightStatisticsService(FakeRepo(listOf(leap2024, leap2028)), clock)

        val stats2024 = service.summarize(userId, requestedTimeZone = "UTC")
        assertEquals(2024, stats2024.referenceYear)
        assertEquals(1, stats2024.currentYear.completedFlightCount)
        assertEquals(0, stats2024.currentYear.plannedFlightCount)
        assertEquals(1, stats2024.allTime.completedFlightCount)
        assertEquals(1, stats2024.allTime.plannedFlightCount)
    }

    @Test
    fun `diverted flight uses actual destination while cancelled unconfirmed and missing coordinates follow policy`() {
        val krkCdg = FlightDistanceCalculator.greatCircleKm(krk, cdg)
        val krkFra = FlightDistanceCalculator.greatCircleKm(krk, fra)

        val diverted = record(
            status = FlightStatus.DIVERTED,
            scheduledDeparture = Instant.parse("2026-06-01T08:00:00Z"),
            actualDeparture = Instant.parse("2026-06-01T08:10:00Z"),
            actualDestinationId = cdgId,
            actualDestLat = cdg.latitude,
            actualDestLon = cdg.longitude
        )
        val cancelled = record(
            status = FlightStatus.CANCELLED,
            scheduledDeparture = Instant.parse("2026-06-02T08:00:00Z")
        )
        val unconfirmed = record(
            status = FlightStatus.UNCONFIRMED,
            scheduledDeparture = Instant.parse("2026-06-03T08:00:00Z")
        )
        val missingCoords = record(
            status = FlightStatus.COMPLETED,
            scheduledDeparture = Instant.parse("2026-06-04T08:00:00Z"),
            actualDeparture = Instant.parse("2026-06-04T08:05:00Z"),
            schedDestLat = null,
            schedDestLon = null
        )

        val clock = Clock.fixed(Instant.parse("2026-07-01T00:00:00Z"), ZoneOffset.UTC)
        val service = FlightStatisticsService(FakeRepo(listOf(diverted, cancelled, unconfirmed, missingCoords)), clock)
        val stats = service.summarize(userId)

        assertEquals("UTC", stats.timeZoneId)
        assertEquals(2026, stats.referenceYear)
        assertEquals(2, stats.currentYear.completedFlightCount)
        assertEquals(1, stats.currentYear.divertedFlightCount)
        assertEquals(1, stats.currentYear.completedOnScheduledRouteCount)
        assertEquals(1, stats.currentYear.unconfirmedFlightCount)
        assertEquals(1, stats.currentYear.cancelledFlightCount)
        assertEquals(krkCdg, stats.currentYear.flownDistanceKm, 1e-6)
        assertEquals(krkFra, stats.currentYear.unconfirmedDistanceKm, 1e-6)
        assertEquals(1, stats.currentYear.flownSegmentsWithDistance)
        assertEquals(1, stats.currentYear.flownSegmentsMissingCoordinates)
        assertTrue(stats.currentYear.isPartialFlownDistance)
        assertFalse(stats.methodology.isActualFlownGpsDistance)
    }

    @Test
    fun `invalid timezone or out-of-range year is rejected cleanly`() {
        val service = FlightStatisticsService(FakeRepo(emptyList()), Clock.systemUTC())

        assertThrows(IllegalArgumentException::class.java) {
            service.summarize(userId, requestedTimeZone = "Mars/Olympus_Mons")
        }
        assertThrows(IllegalArgumentException::class.java) {
            service.summarize(userId, requestedYear = 1800)
        }
        assertThrows(IllegalArgumentException::class.java) {
            service.summarize(userId, requestedYear = 2500)
        }
    }

    @Test
    fun `monthly activity respects caller IANA timezone month boundaries and emits all 12 months`() {
        // 2026-06-30T23:30:00Z is June in UTC, but July 1 01:30+02:00 in Europe/Warsaw.
        val monthBoundaryFlight = record(
            status = FlightStatus.COMPLETED,
            scheduledDeparture = Instant.parse("2026-06-30T23:30:00Z"),
            actualDeparture = Instant.parse("2026-06-30T23:30:00Z")
        )
        val clock = Clock.fixed(Instant.parse("2026-08-01T12:00:00Z"), ZoneOffset.UTC)
        val service = FlightStatisticsService(FakeRepo(listOf(monthBoundaryFlight)), clock)

        val utcStats = service.summarize(userId, requestedTimeZone = "UTC", requestedYear = 2026)
        assertEquals(12, utcStats.monthlyActivity.size)
        assertEquals(1, utcStats.monthlyActivity[5].completedFlightCount) // June
        assertEquals(0, utcStats.monthlyActivity[6].completedFlightCount) // July

        val warsawStats = service.summarize(userId, requestedTimeZone = "Europe/Warsaw", requestedYear = 2026)
        assertEquals(12, warsawStats.monthlyActivity.size)
        assertEquals(0, warsawStats.monthlyActivity[5].completedFlightCount) // June
        assertEquals(1, warsawStats.monthlyActivity[6].completedFlightCount) // July
    }

    private fun record(
        status: FlightStatus,
        scheduledDeparture: Instant,
        actualDeparture: Instant? = null,
        originLat: Double? = krk.latitude,
        originLon: Double? = krk.longitude,
        schedDestLat: Double? = fra.latitude,
        schedDestLon: Double? = fra.longitude,
        actualDestinationId: UUID? = null,
        actualDestLat: Double? = null,
        actualDestLon: Double? = null
    ) = FlightStatisticsRecord(
        activityId = UUID.randomUUID(),
        status = status,
        scheduledDepartureAt = scheduledDeparture,
        actualDepartureAt = actualDeparture,
        originAirportId = krkId,
        originLatitude = originLat,
        originLongitude = originLon,
        scheduledDestinationAirportId = fraId,
        scheduledDestinationLatitude = schedDestLat,
        scheduledDestinationLongitude = schedDestLon,
        actualDestinationAirportId = actualDestinationId,
        actualDestinationLatitude = actualDestLat,
        actualDestinationLongitude = actualDestLon
    )

    private class FakeRepo(private val records: List<FlightStatisticsRecord>) : FlightStatisticsRepository {
        override fun findFlightSegmentsForStatistics(userId: UUID): List<FlightStatisticsRecord> = records
    }
}
