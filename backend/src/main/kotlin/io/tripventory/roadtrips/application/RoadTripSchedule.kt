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
            // Only tz database ids (Europe/Warsaw, UTC, GMT, Etc/GMT+5): offset strings such as "+02:00", "UTC+1" or "Z" are refused.
            require(zoneId in ZoneId.getAvailableZoneIds()) { "The trip time zone must be an IANA zone id such as Europe/Warsaw" }
            val zone = ZoneId.of(zoneId)
            val start = instantOf(LocalDateTime.of(startsOn, startTime), zone, "start")
            val end = instantOf(LocalDateTime.of(endsOn, endTime), zone, "end")
            require(start < end) { "Trip start must be before its end (check the dates and times)" }
            return RoadTripSchedule(startTime, endTime, zone, TemporalRange(start, end))
        }

        internal fun instantOf(local: LocalDateTime, zone: ZoneId, label: String): Long {
            val offsets = zone.rules.getValidOffsets(local)
            require(offsets.isNotEmpty()) { "The trip $label time does not exist in ${zone.id} because clocks skip forward. Choose another time." }
            require(offsets.size == 1) { "The trip $label time occurs twice in ${zone.id} because clocks go back. Choose another time." }
            return local.toInstant(offsets.single()).toEpochMilli()
        }
    }
}

/**
 * What a retrospective trip remembers of its clock times: both, or only the start hour, or only the end hour. Only a complete
 * schedule (both dates and both times) has a UTC [range] and takes part in overlap checks; a partial one is kept for display and
 * never blocks or is blocked by other activities, because its real interval is unknown. Times are never guessed or shifted.
 */
data class RoadTripClock(val startTime: LocalTime?, val endTime: LocalTime?, val zone: ZoneId, val range: TemporalRange?) {
    companion object {
        fun resolve(startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?): RoadTripClock? {
            if (startTime == null && endTime == null && timeZoneId.isNullOrBlank()) return null
            require(startTime != null || endTime != null) { "Give a start time, an end time, or both" }
            require(startTime == null || startsOn != null) { "A start time needs the trip start date" }
            require(endTime == null || endsOn != null) { "An end time needs the trip end date" }
            if (startTime != null && endTime != null && startsOn != null && endsOn != null) {
                val full = RoadTripSchedule.resolve(startsOn, endsOn, startTime, endTime, timeZoneId)!!
                return RoadTripClock(full.startTime, full.endTime, full.zone, full.range)
            }
            val zoneId = requireNotNull(timeZoneId?.takeIf { it.isNotBlank() }) { "Trip times require a time zone" }
            require(zoneId in ZoneId.getAvailableZoneIds()) { "The trip time zone must be an IANA zone id such as Europe/Warsaw" }
            val zone = ZoneId.of(zoneId)
            if (startTime != null) RoadTripSchedule.instantOf(LocalDateTime.of(startsOn!!, startTime), zone, "start")
            if (endTime != null) RoadTripSchedule.instantOf(LocalDateTime.of(endsOn!!, endTime), zone, "end")
            return RoadTripClock(startTime, endTime, zone, null)
        }
    }
}
