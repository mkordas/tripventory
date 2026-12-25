package io.tripventory.compose

import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

internal data class AirportLocalTimeReading(val time: String, val utcOffset: String)

internal expect fun browserAirportClock(epochMillis: Double, zoneId: String): String?

private fun airportClockFromBrowser(instant: Instant, zoneId: String): AirportLocalTimeReading? {
    val value = browserAirportClock(instant.toEpochMilliseconds().toDouble(), zoneId) ?: return null
    val separator = value.indexOf('|')
    if (separator <= 0 || separator == value.lastIndex) return null
    return AirportLocalTimeReading(value.substring(0, separator), value.substring(separator + 1))
}

/** Only the supplied airport zone is used; an unknown zone is never replaced with the device zone. */
internal fun airportLocalTime(instant: Instant, zoneId: String?): AirportLocalTimeReading? {
    if (zoneId.isNullOrBlank()) return null
    val zone = runCatching { TimeZone.of(zoneId) }.getOrNull()
        ?: return airportClockFromBrowser(instant, zoneId)
    val local = instant.toLocalDateTime(zone)
    val offset = zone.offsetAt(instant).toString()
    val time = local.hour.toString().padStart(2, '0') + ":" + local.minute.toString().padStart(2, '0')
    return AirportLocalTimeReading(time, if (offset == "Z") "UTC" else "UTC$offset")
}

internal fun airportOffsetAt(instant: Instant, zoneId: String): kotlinx.datetime.UtcOffset? {
    val value = airportLocalTime(instant, zoneId)?.utcOffset ?: return null
    if (value == "UTC") return kotlinx.datetime.UtcOffset.ZERO
    return runCatching { kotlinx.datetime.UtcOffset.parse(value.removePrefix("UTC")) }.getOrNull()
}
