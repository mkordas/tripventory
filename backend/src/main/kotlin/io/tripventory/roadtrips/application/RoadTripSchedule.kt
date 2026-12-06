package io.tripventory.roadtrips.application

import io.tripventory.shared.domain.TemporalRange
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Local clock times of a retrospective road trip. The wall-clock values and the IANA zone are kept as entered; [range]
 * is the UTC interval used to compare the trip with the rest of the timeline. Times are never shifted: a local time that
 * does not exist or occurs twice because of a clock change is rejected so the user can pick an unambiguous one.
 */
data class RoadTripSchedule(val startTime: LocalTime, val endTime: LocalTime, val zone: ZoneId, val range: TemporalRange) {
    companion object {
        /** Null when no times were given; throws [IllegalArgumentException] for a partial or invalid combination. */
        fun resolve(startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?): RoadTripSchedule? {
            if (startTime == null && endTime == null && timeZoneId.isNullOrBlank()) return null
            require(startTime != null && endTime != null) { "Give both a start time and an end time, or neither" }
            require(startsOn != null && endsOn != null) { "Trip times require trip start and end dates" }
            val zoneId = requireNotNull(timeZoneId?.takeIf { it.isNotBlank() }) { "Trip times require a time zone" }
            // Only region ids such as Europe/Warsaw: a fixed offset ("+02:00", "UTC+1", "Z") cannot follow later clock changes.
            require(zoneId in ZoneId.getAvailableZoneIds() && '/' in zoneId || zoneId == "UTC") { "The trip time zone must be an IANA region such as Europe/Warsaw" }
            val zone = ZoneId.of(zoneId)
            val start = instantOf(LocalDateTime.of(startsOn, startTime), zone, "start")
            val end = instantOf(LocalDateTime.of(endsOn, endTime), zone, "end")
            require(start < end) { "Trip start must be before its end (check the dates and times)" }
            return RoadTripSchedule(startTime, endTime, zone, TemporalRange(start, end))
        }

        private fun instantOf(local: LocalDateTime, zone: ZoneId, label: String): Long {
            val offsets = zone.rules.getValidOffsets(local)
            require(offsets.isNotEmpty()) { "The trip $label time does not exist in ${zone.id} because clocks skip forward. Choose another time." }
            require(offsets.size == 1) { "The trip $label time occurs twice in ${zone.id} because clocks go back. Choose another time." }
            return local.toInstant(offsets.single()).toEpochMilli()
        }
    }
}
