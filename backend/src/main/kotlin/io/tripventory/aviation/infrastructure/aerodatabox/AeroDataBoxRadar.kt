package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.shared.api.AircraftRadarDto
import io.tripventory.shared.api.RadarLegDto
import io.tripventory.shared.api.RadarPositionDto
import io.tripventory.shared.flight.registrationKey
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime

internal fun AeroDataBoxClient.movements(tail: String, date: LocalDate, denied: () -> Unit): List<RadarLegDto> {
    require(registrationKey(tail) == tail)
    val result = get(AeroDataBoxClient.Operation.RADAR, validate = { it == null || it.isArray || it.path("items").isArray },
        waitForPacing = true, onLocalDenial = denied) { uri ->
        uri.path("/flights/reg/{registration}/{date}").queryParam("dateLocalRole", "Both")
            .queryParam("withLocation", true).build(tail, date)
    } ?: return emptyList()
    val fetched = observationTime().toEpochMilli()
    return (if (result.isArray) result else result.path("items")).mapNotNull { it.movement(tail, fetched) }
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

private fun JsonNode.movement(tail: String, fetched: Long): RadarLegDto? {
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
            it.reportedAt in start.minus(3600000L)..fetched
        } else null, dep.path("runwayTime").millis("utc")?.takeIf { it <= fetched }, fetched)
}

internal fun rotation(rows: List<RadarLegDto>, origin: String, start: Instant, fetched: Long): AircraftRadarDto {
    val window = start.minusSeconds(172800).toEpochMilli() until start.toEpochMilli()
    var conflict = false
    val ordered = rows.filter { (it.departure ?: Long.MIN_VALUE) in window }.map {
        it.copy(number = it.number.uppercase().filterNot(Char::isWhitespace), from = it.from.uppercase(), to = it.to.uppercase())
    }.groupBy { listOf(it.number, it.from, it.to, it.departure) }.values.map { versions ->
        val newest = versions.maxBy { it.updated ?: Long.MIN_VALUE }
        val tied = versions.filter { it.updated == newest.updated }
        if (tied.map { it.copy(position = null, fetchedAt = null) }.distinct().size > 1) conflict = true
        val fix = versions.mapNotNull { it.position }.filter { it.reportedAt <= fetched }.maxByOrNull { it.reportedAt }
        newest.copy(position = fix.takeIf { newest.status == "DEPARTED" })
    }.sortedBy { it.departure }
    val chain = ordered.filter { it.status != "CANCELLED" }
    val last = chain.lastOrNull()
    val active = chain.filter { it.status == "DEPARTED" }
    val measured = active.singleOrNull()
    val relevant = if (measured == null) chain else chain.drop((chain.indexOf(measured) - 1).coerceAtLeast(0))
    if (active.size > 1 || relevant.zipWithNext().any { (a, b) ->
            a.departure == b.departure || a.status == "DEPARTED" && b.status != "SCHEDULED" ||
                a.status == "ARRIVED" && b.takeoff != null &&
                listOfNotNull(a.runway, a.stand).any { it > requireNotNull(b.takeoff) && it <= fetched }
        }) conflict = true
    val breakAt = chain.zipWithNext().indexOfLast { (a, b) -> a.to != b.from || a.status in setOf("DIVERTED", "RETURNED") }
    val uncertain = relevant.zipWithNext().any { (a, b) ->
        b.status == "SCHEDULED" && (a.stand ?: a.runway ?: Long.MIN_VALUE) > requireNotNull(b.departure)
    } && last?.status == "SCHEDULED"
    val broken = last?.status != "DEPARTED" && breakAt >= 0 && (breakAt == chain.size - 2 || chain.take(breakAt + 1).any { it.status == "DEPARTED" })
    val stamp = last?.fetchedAt ?: fetched
    val reason = when {
        conflict -> "CONFLICT"
        last == null -> if (ordered.isEmpty()) "EMPTY" else "STATUS"
        uncertain -> "UNCERTAIN"
        broken || last.to != origin || last.from == origin -> "GAP"
        last.status !in setOf("DEPARTED", "ARRIVED", "SCHEDULED") -> "STATUS"
        (last.updated == null || fetched - requireNotNull(last.updated) !in 0L until 300000L) &&
            !(last.status == "ARRIVED" && last.stand?.let { fetched - it in 0..21600000L } == true) -> "STALE"
        (last.stand ?: last.runway ?: last.scheduledArrival ?: requireNotNull(last.departure)) < fetched - 21600000L -> "HISTORY"
        else -> null
    }
    // Limit completed history only. Never splice the measured leg onto a disconnected suffix.
    val tail = ordered.takeLast(5)
    val legs = if (measured != null && measured !in tail) ordered.drop(ordered.indexOf(measured)) else tail
    return AircraftRadarDto("AERODATABOX", stamp, legs, reason == null && last in legs, reason,
        decisionVersion = 1, predecessor = legs.indexOfFirst { it == last }.takeIf { it >= 0 && reason == null },
        active = legs.indexOfFirst { it == active.singleOrNull() }.takeIf { it >= 0 && !conflict })
}
