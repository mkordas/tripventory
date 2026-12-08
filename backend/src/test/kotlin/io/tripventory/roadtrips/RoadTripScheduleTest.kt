package io.tripventory.roadtrips

import io.tripventory.roadtrips.application.RoadTripSchedule
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

class RoadTripScheduleTest {
    private val day = LocalDate.parse("2026-05-01")

    @Test
    fun noTimesMeansNoSchedule() {
        assertNull(RoadTripSchedule.resolve(day, day, null, null, null))
        assertNull(RoadTripSchedule.resolve(null, null, null, null, null))
    }

    @Test
    fun resolvesLocalTimesToUtcRange() {
        val s = RoadTripSchedule.resolve(day, LocalDate.parse("2026-05-02"), LocalTime.of(9, 30), LocalTime.of(18, 0), "Europe/Warsaw")!!
        assertEquals(Instant.parse("2026-05-01T07:30:00Z").toEpochMilli(), s.range.startEpochMillis)
        assertEquals(Instant.parse("2026-05-02T16:00:00Z").toEpochMilli(), s.range.endEpochMillis)
    }

    @Test
    fun twoTripsOnTheSameDayDoNotOverlapWhenHoursDiffer() {
        val morning = RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(12, 0), "Europe/Warsaw")!!
        val evening = RoadTripSchedule.resolve(day, day, LocalTime.of(12, 0), LocalTime.of(20, 0), "Europe/Warsaw")!!
        assertEquals(false, morning.range.overlaps(evening.range))
    }

    @Test
    fun multiDayTripOccupiesTheWholeSpanSoNoFlightFitsInside() {
        val trip = RoadTripSchedule.resolve(day, LocalDate.parse("2026-05-14"), LocalTime.of(9, 0), LocalTime.of(18, 0), "UTC")!!
        val flightInside = io.tripventory.shared.domain.TemporalRange(
            Instant.parse("2026-05-07T08:00:00Z").toEpochMilli(), Instant.parse("2026-05-07T10:00:00Z").toEpochMilli()
        )
        assertEquals(true, trip.range.overlaps(flightInside))
    }

    @Test
    fun rejectsPartialOrInvalidInput() {
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), null, "Europe/Warsaw") }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(9, 0), null) }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(null, null, LocalTime.of(8, 0), LocalTime.of(9, 0), "Europe/Warsaw") }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(9, 0), "Not/AZone") }
        listOf("+02:00", "UTC+1", "Z", "UTC+00:00").forEach { zone ->
            assertThrows<IllegalArgumentException>(zone) { RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(9, 0), zone) }
        }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(day, day, LocalTime.of(9, 0), LocalTime.of(9, 0), "Europe/Warsaw") }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(day, day, LocalTime.of(10, 0), LocalTime.of(9, 0), "Europe/Warsaw") }
    }

    @Test
    fun acceptsTzDatabaseIdsIncludingGmtAndUtc() {
        listOf("UTC", "GMT", "Europe/Warsaw", "Etc/GMT+5").forEach { zone ->
            RoadTripSchedule.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(9, 0), zone)
        }
    }

    @Test
    fun clockChangeTimesAreRejectedNotShifted() {
        val gap = LocalDate.parse("2026-03-29") // Warsaw: 02:30 does not exist
        val overlap = LocalDate.parse("2026-10-25") // Warsaw: 02:30 occurs twice
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(gap, gap, LocalTime.of(2, 30), LocalTime.of(5, 0), "Europe/Warsaw") }
        assertThrows<IllegalArgumentException> { RoadTripSchedule.resolve(overlap, overlap, LocalTime.of(2, 30), LocalTime.of(5, 0), "Europe/Warsaw") }
    }

    @Test
    fun aPartialClockIsKeptButNeverOccupiesTheTimeline() {
        val startOnly = io.tripventory.roadtrips.application.RoadTripClock.resolve(day, null, LocalTime.of(8, 30), null, "Europe/Warsaw")!!
        assertEquals(LocalTime.of(8, 30), startOnly.startTime)
        assertNull(startOnly.endTime)
        assertNull(startOnly.range)
        val endOnly = io.tripventory.roadtrips.application.RoadTripClock.resolve(null, day, null, LocalTime.of(21, 0), "UTC")!!
        assertNull(endOnly.range)
        val full = io.tripventory.roadtrips.application.RoadTripClock.resolve(day, day, LocalTime.of(8, 0), LocalTime.of(9, 0), "UTC")!!
        assertEquals(true, full.range != null)
        assertNull(io.tripventory.roadtrips.application.RoadTripClock.resolve(day, day, null, null, null))
    }

    @Test
    fun aPartialClockStillNeedsItsDateAndAZone() {
        assertThrows<IllegalArgumentException> { io.tripventory.roadtrips.application.RoadTripClock.resolve(null, day, LocalTime.of(8, 0), null, "UTC") }
        assertThrows<IllegalArgumentException> { io.tripventory.roadtrips.application.RoadTripClock.resolve(day, day, LocalTime.of(8, 0), null, null) }
        assertThrows<IllegalArgumentException> { io.tripventory.roadtrips.application.RoadTripClock.resolve(day, day, null, null, "UTC") }
        assertThrows<IllegalArgumentException> { io.tripventory.roadtrips.application.RoadTripClock.resolve(day, day, LocalTime.of(2, 30), null, "Not/AZone") }
    }
}
