package io.tripventory.aviation.domain

import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

data class FlightTime(
    val localDateTime: LocalDateTime,
    val zoneId: ZoneId,
    val offset: ZoneOffset,
    val instant: Instant
) {
    init {
        require(offset in zoneId.rules.getValidOffsets(localDateTime)) {
            "Offset $offset is not valid for $localDateTime in $zoneId"
        }
        require(localDateTime.toInstant(offset) == instant) {
            "Local time, offset and UTC instant do not describe the same moment"
        }
    }

    companion object {
        fun resolve(localDateTime: LocalDateTime, zoneId: ZoneId): FlightTime {
            val validOffsets = zoneId.rules.getValidOffsets(localDateTime)
            require(validOffsets.isNotEmpty()) { "Local time does not exist due to a daylight-saving transition" }
            require(validOffsets.size == 1) { "Local time is ambiguous; an explicit UTC offset is required" }
            return resolve(localDateTime, zoneId, validOffsets.single())
        }

        fun resolve(localDateTime: LocalDateTime, zoneId: ZoneId, offset: ZoneOffset) =
            FlightTime(localDateTime, zoneId, offset, localDateTime.toInstant(offset))
    }
}
