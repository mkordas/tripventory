package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.DetailLeg
import io.tripventory.aviation.application.FlightDetailTimesProvider
import io.tripventory.shared.api.FlightDetailTimesDto
import tools.jackson.databind.JsonNode
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId

internal fun AeroDataBoxClient.numberItems(
    flightNumber: String,
    date: LocalDate,
    operation: AeroDataBoxClient.Operation = AeroDataBoxClient.Operation.NUMBER,
): JsonNode? {
    val response = this.get(operation, validate = {
        it == null || it.isArray || it.path("items").isArray
    }) { builder ->
        builder.path("/flights/number/{number}/{date}")
            .queryParam("dateLocalRole", "Departure")
            .queryParam("withAircraftImage", false)
            .queryParam("withLocation", false)
            .build(flightNumber, date.toString())
    }
    return response?.takeIf(JsonNode::isArray) ?: response?.path("items")?.takeIf(JsonNode::isArray)
}

internal class AeroDataBoxDetailTimes(
    private val client: AeroDataBoxClient,
    private val zones: (Pair<java.util.UUID, java.util.UUID>) -> Pair<ZoneId, ZoneId>?,
) : FlightDetailTimesProvider {
    override fun lookup(leg: DetailLeg): FlightDetailTimesDto? {
        // Historical airport codes may have been reassigned since the flight.
        val (origin, destination) = zones(leg.airportIds) ?: return null
        val items = client.numberItems(leg.number, leg.date, AeroDataBoxClient.Operation.DETAIL) ?: return null
        // Imports may have saved the delayed time as the schedule. Never guess between repeat legs.
        val item = items.singleOrNull { row ->
            row.text("number")?.filterNot(Char::isWhitespace).equals(leg.number, ignoreCase = true) &&
                row.path("departure").path("airport").text("iata").equals(leg.origin, ignoreCase = true) &&
                row.path("arrival").path("airport").text("iata").equals(leg.destination, ignoreCase = true) &&
                row.path("departure").time("scheduledTime")?.atZone(origin)?.toLocalDate() == leg.date
        } ?: return null
        if (item.text("status")?.uppercase() in setOf("CANCELLED", "CANCELED", "DIVERTED")) return null
        val dep = item.path("departure")
        val arr = item.path("arrival")
        val start = dep.time("scheduledTime") ?: return null
        val end = arr.time("scheduledTime")
        if (end != null && end <= start) return null
        val now = Instant.now()
        val takeoff = dep.time("runwayTime")?.takeIf { it <= now }
        val landing = arr.time("runwayTime")?.takeIf { it <= now }
        if (takeoff != null && landing != null && landing <= takeoff) return null
        return FlightDetailTimesDto(
            scheduledDeparture = start.local(origin),
            scheduledArrival = end?.local(destination),
            revisedDeparture = (dep.time("revisedTime") ?: dep.time("predictedTime"))?.local(origin),
            revisedArrival = (arr.time("revisedTime") ?: arr.time("predictedTime"))?.local(destination),
            runwayDeparture = takeoff?.local(origin),
            runwayArrival = landing?.local(destination),
        )
    }

    private fun Instant.local(zone: ZoneId) = atZone(zone).toLocalDateTime().toString()

    private fun JsonNode.text(name: String) = path(name).takeIf { it.isValueNode && !it.isNull }?.asString()

    private fun JsonNode.time(field: String): Instant? {
        val raw = path(field).text("utc") ?: return null
        return runCatching { OffsetDateTime.parse(raw.trim().replace(' ', 'T')).toInstant() }.getOrNull()
    }
}
