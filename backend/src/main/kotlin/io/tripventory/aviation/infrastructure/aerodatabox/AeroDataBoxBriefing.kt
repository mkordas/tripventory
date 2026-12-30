package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.api.FlightMedianDto
import io.tripventory.shared.api.FlightPhotoDto
import io.tripventory.shared.api.FlightStationDto
import tools.jackson.databind.JsonNode
import java.net.URI
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.math.roundToInt

internal fun JsonNode.label(field: String, limit: Int = 96) =
    path(field).takeIf { it.isString }?.asString()?.trim()?.takeIf { value ->
        value.length in 1..limit && value.none { it.isISOControl() || it.category == CharCategory.FORMAT }
    }

internal fun JsonNode.station(iata: String, departure: Boolean): FlightStationDto? {
    val terminal = label("terminal")
    val gate = label("gate")
    val checkIn = if (departure) label("checkInDesk") else null
    val belt = if (departure) null else label("baggageBelt")
    if (terminal == null && gate == null && checkIn == null && belt == null) return null
    return FlightStationDto(iata, terminal, gate, checkIn, belt)
}

// Link to the credited source on explicit tap. Never embed third-party HTML or fetch arbitrary URLs.
internal fun JsonNode.photoReference(): FlightPhotoDto? {
    val page = label("webUrl", 1024) ?: return null
    val uri = runCatching { URI(page) }.getOrNull() ?: return null
    if (uri.scheme != "https" || uri.rawAuthority != "commons.wikimedia.org" ||
        !uri.rawPath.startsWith("/wiki/File:") || uri.rawQuery != null || uri.fragment != null) return null
    return FlightPhotoDto(page, label("author") ?: return null, label("license") ?: return null)
}

internal fun AeroDataBoxClient.flightMedians(number: String): FlightDetailTimesDto? {
    val response = get(AeroDataBoxClient.Operation.DETAIL_DELAYS, waitForPacing = true) {
        it.path("/flights/{number}/delays").build(number)
    } ?: return FlightDetailTimesDto(delaysAvailable = true)
    if (!response.label("number")?.filterNot(Char::isWhitespace).equals(number, true)) return null
    val medians = listOf("origins", "destinations").flatMap { side ->
        val rows = response.path(side)
        if (!rows.isArray) emptyList() else rows.take(100).mapNotNull { it.median(side == "origins") }
    }
    return FlightDetailTimesDto(delaysAvailable = true, delays = medians)
}

private val duration = Regex("(-?)([0-9]{2}):([0-5][0-9]):([0-5][0-9])")

private fun JsonNode.median(departure: Boolean): FlightMedianDto? {
    // FlightAndHour overlaps the overall cohort. Never average those medians.
    if (label("class") != "Flight") return null
    val airport = label("airportIcao")?.takeIf { it.matches(Regex("[A-Z0-9]{4}")) } ?: return null
    val sample = path("numConsideredFlights").takeIf { it.isIntegralNumber }?.asString()?.toIntOrNull() ?: return null
    if (sample <= 0) return null
    val (sign, hours, minutes, seconds) = duration.matchEntire(label("medianDelay") ?: return null)?.destructured ?: return null
    val magnitude = hours.toInt() * 60 + minutes.toInt() + (seconds.toInt() / 60.0).roundToInt()
    fun utc(field: String) = label(field)?.let {
        runCatching { OffsetDateTime.parse(it.replace(' ', 'T')).withOffsetSameInstant(ZoneOffset.UTC) }.getOrNull()
    }
    val start = utc("fromUtc") ?: return null
    val end = utc("toUtc") ?: return null
    if (end < start) return null
    return FlightMedianDto(airport, departure, if (sign == "-") -magnitude else magnitude, sample,
        start.toLocalDate().toString(), end.toLocalDate().toString())
}
