package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightTimelineServiceTest {
    private val userId = UUID.fromString("11111111-1111-4111-8111-111111111111")

    @Test
    fun `normalizes filters and computes pagination flags`() {
        val repo = FakeFlightTimelineRepository(
            totalCount = 25,
            records = listOf(sampleRecord())
        )
        val service = FlightTimelineService(repo)

        val page = service.timeline(
            userId = userId,
            page = 1,
            size = 10,
            year = 2026,
            requestedTimeZone = "America/New_York",
            airline = " lo ",
            airport = " krk ",
            status = "completed"
        )

        val captured = repo.lastQuery!!
        assertEquals("LO", captured.airline)
        assertEquals("KRK", captured.airport)
        assertEquals(FlightStatus.COMPLETED, captured.status)
        assertEquals("America/New_York", captured.timeZoneId)
        assertEquals(2026, captured.year)
        assertTrue(page.hasNext)
        assertEquals(25L, page.totalCount)
        assertEquals(1, page.items.size)
    }

    @Test
    fun `skips page query when offset exceeds totalCount`() {
        val repo = FakeFlightTimelineRepository(totalCount = 5, records = listOf(sampleRecord()))
        val service = FlightTimelineService(repo)

        val page = service.timeline(userId = userId, page = 1, size = 10)

        assertFalse(repo.pageQueried)
        assertTrue(page.items.isEmpty())
        assertFalse(page.hasNext)
    }

    @Test
    fun `rejects invalid pagination, timezone, airport, and status parameters`() {
        val service = FlightTimelineService(FakeFlightTimelineRepository(0, emptyList()))

        assertFailsWith<IllegalArgumentException> { service.timeline(userId, page = -1) }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, size = 0) }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, size = 101) }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, year = 1800) }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, requestedTimeZone = "Mars/Olympus") }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, airport = "KR") }
        assertFailsWith<IllegalArgumentException> { service.timeline(userId, status = "BOARDING") }
    }

    private fun sampleRecord() = FlightTimelineRecord(
        id = UUID.randomUUID(),
        userId = userId,
        status = FlightStatus.COMPLETED,
        flightNumber = "LO381",
        marketingCarrierCode = "LO",
        operatingCarrierCode = "LO",
        originIata = "KRK",
        destinationIata = "FRA",
        actualDestinationIata = null,
        scheduledDeparture = FlightTime(
            LocalDateTime.of(2026, 5, 10, 8, 0),
            ZoneId.of("Europe/Warsaw"),
            ZoneOffset.ofHours(2),
            Instant.parse("2026-05-10T06:00:00Z")
        ),
        scheduledArrival = FlightTime(
            LocalDateTime.of(2026, 5, 10, 9, 45),
            ZoneId.of("Europe/Berlin"),
            ZoneOffset.ofHours(2),
            Instant.parse("2026-05-10T07:45:00Z")
        ),
        actualDeparture = null,
        actualArrival = null,
        aircraftTypeCode = "E95",
        actualAircraftRegistration = null,
        provenance = FlightTimelineProvenance(
            scheduleSource = "DEMO",
            dataQualityLabel = "PERSISTED_SCHEDULE_CANDIDATE",
            actualDepartureSource = null,
            actualArrivalSource = null,
            aircraftSource = null,
            actualDestinationSource = null,
            manualCorrectionAt = null
        ),
        createdAt = Instant.parse("2026-05-01T10:00:00Z"),
        rowVersion = 0L
    )

    private class FakeFlightTimelineRepository(
        private val totalCount: Long,
        private val records: List<FlightTimelineRecord>
    ) : FlightTimelineRepository {
        var lastQuery: FlightTimelineQuery? = null
        var pageQueried = false

        override fun findTimelinePage(query: FlightTimelineQuery): List<FlightTimelineRecord> {
            pageQueried = true
            lastQuery = query
            return records
        }

        override fun countTimeline(query: FlightTimelineQuery): Long {
            lastQuery = query
            return totalCount
        }

        override fun findTimelineFacets(userId: UUID, timeZoneId: String) =
            FlightTimelineFacets(listOf(2026), listOf("LO"), listOf("FRA", "KRK"))
    }
}
