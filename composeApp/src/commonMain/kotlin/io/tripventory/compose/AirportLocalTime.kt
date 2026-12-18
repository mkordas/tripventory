package io.tripventory.compose

import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal data class AirportLocalTimeReading(val time: String, val utcOffset: String)

/** Only the supplied airport zone is used; an unknown zone is never replaced with the device zone. */
internal fun airportLocalTime(instant: Instant, zoneId: String?): AirportLocalTimeReading? {
    if (zoneId.isNullOrBlank()) return null
    val zone = runCatching { TimeZone.of(zoneId) }.getOrNull() ?: return null
    val local = instant.toLocalDateTime(zone)
    val offset = zone.offsetAt(instant).toString()
    val time = local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0')
    return AirportLocalTimeReading(time, if (offset == "Z") "UTC" else "UTC$offset")
}
