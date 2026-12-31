package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.shared.api.AircraftRadarDto
import io.tripventory.shared.api.RadarLegDto
import io.tripventory.shared.api.RadarPositionDto
import io.tripventory.shared.flight.registrationKey
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

internal fun AeroDataBoxClient.movements(tail: String, date: LocalDate): List<RadarLegDto> {
    require(registrationKey(tail) == tail)
    val result = get(AeroDataBoxClient.Operation.RADAR, validate = { it == null || it.isArray || it.path("items").isArray },
        waitForPacing = true) { uri ->
        uri.path("/flights/reg/{registration}/{date}").queryParam("dateLocalRole", "Both")
            .queryParam("withLocation", true).build(tail, date)
    } ?: return emptyList()
    return (if (result.isArray) result else result.path("items")).mapNotNull { it.movement(tail) }
}

private fun JsonNode.label(key: String) = path(key).takeIf { it.isString }?.asString()?.uppercase()
private fun JsonNode.millis(key: String) = path(key).takeIf { it.isString }?.asString()?.let {
    runCatching { OffsetDateTime.parse(it.trim().replace(' ', 'T')).toInstant().toEpochMilli() }.getOrNull()
}

// A status timestamp is not an aircraft fix. Only retain a complete provider observation.
internal fun JsonNode.radarPosition(): RadarPositionDto? {
    fun JsonNode.number(key: String) = path(key).takeIf { it.isNumber }?.asDouble()?.takeIf(Double::isFinite)
    val lat = number("lat")?.takeIf { it in -90.0..90.0 } ?: return null
    val lon = number("lon")?.takeIf { it in -180.0..180.0 } ?: return null
    val at = millis("reportedAtUtc") ?: return null
    val heading = listOfNotNull(path("trueTrack").number("deg"), path("track").number("deg"), number("heading"))
        .firstOrNull { it in 0.0..360.0 }
    return RadarPositionDto(lat, lon, at, heading)
}

private fun JsonNode.movement(tail: String): RadarLegDto? {
    if (registrationKey(path("aircraft").label("reg")) != tail || label("codeshareStatus") == "ISCODESHARED") return null
    val number = label("number")?.replace(" ", "")?.takeIf { it.matches(Regex("[A-Z0-9]{3,9}")) } ?: return null
    fun JsonNode.port() = path("airport").label("iata")?.takeIf { it.matches(Regex("[A-Z]{3}")) }
    val dep = path("departure")
    val arr = path("arrival")
    val start = dep.path("scheduledTime").millis("utc") ?: return null
    val runway = arr.path("runwayTime").millis("utc")
    // In the Direct contract revisedTime alone may describe the runway.
    val stand = arr.path("revisedTime").millis("utc")?.takeIf { runway != null && it > runway && it > start }
    val status = when (label("status")) {
        "DEPARTED", "ENROUTE", "APPROACHING" -> "DEPARTED"
        "ARRIVED" -> "ARRIVED"
        "CANCELED", "CANCELEDUNCERTAIN", "CANCELLED" -> "CANCELLED"
        "DIVERTED" -> "DIVERTED"
        "RETURNED" -> "RETURNED"
        "EXPECTED", "CHECKIN", "BOARDING", "GATECLOSED", "DELAYED" -> "SCHEDULED"
        else -> null
    }
    return RadarLegDto(number, dep.port() ?: return null, arr.port() ?: return null, start,
        arr.path("scheduledTime").millis("utc"), stand, runway, status, millis("lastUpdatedUtc"),
        if (status == "DEPARTED") path("location").radarPosition()?.takeIf {
            Instant.now().toEpochMilli() - it.reportedAt in 0L until 300000L
        } else null)
}

internal fun rotation(rows: List<RadarLegDto>, origin: String, start: Instant, fetched: Long): AircraftRadarDto {
    val legs = rows.filter { (it.departure ?: Long.MIN_VALUE) in start.minusSeconds(172800).toEpochMilli() until start.toEpochMilli() }
        .distinct().sortedBy { it.departure }.takeLast(5)
    val last = legs.lastOrNull()
    val reason = when {
        last == null -> "EMPTY"
        last.to != origin || last.from == origin -> "GAP"
        last.status !in setOf("DEPARTED", "ARRIVED", "SCHEDULED") -> "STATUS"
        legs.dropLast(1).any { it.departure == last.departure || (it.stand ?: it.runway ?: it.departure ?: Long.MIN_VALUE) > requireNotNull(last.departure) } -> "CONFLICT"
        last.updated == null || fetched - requireNotNull(last.updated) !in 0L until 300000L -> "STALE"
        (last.stand ?: last.runway ?: last.scheduledArrival ?: requireNotNull(last.departure)) < fetched - 21600000L -> "HISTORY"
        else -> null
    }
    return AircraftRadarDto("AERODATABOX", fetched, legs, reason == null, reason)
}
