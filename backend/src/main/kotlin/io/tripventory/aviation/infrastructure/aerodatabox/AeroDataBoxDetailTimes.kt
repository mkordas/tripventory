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
    val plan = operation == AeroDataBoxClient.Operation.DETAIL_PLAN
    val response = this.get(operation, validate = {
        it == null || it.isArray || it.path("items").isArray
    }) { builder ->
        builder.path("/flights/number/{number}/{date}")
            .queryParam("dateLocalRole", "Departure")
            .queryParam("withAircraftImage", plan || operation == AeroDataBoxClient.Operation.DETAIL)
            .queryParam("withLocation", false)
            .apply { if (plan) queryParam("withFlightPlan", true) }
            .build(flightNumber, date.toString())
    }
    return response?.takeIf(JsonNode::isArray) ?: response?.path("items")?.takeIf(JsonNode::isArray)
}

internal class AeroDataBoxDetailTimes(
    private val client: AeroDataBoxClient,
    private val plan: Boolean = false,
    private val delays: Boolean = false,
    private val zones: (Pair<java.util.UUID, java.util.UUID>) -> Pair<ZoneId, ZoneId>?,
) : FlightDetailTimesProvider {
    override fun lookup(leg: DetailLeg): FlightDetailTimesDto? {
        // Statistics are public cohorts keyed only by flight number, not a
        // timetable lookup requiring the recorded leg's historical time zones.
        if (leg.delays) return if (delays) client.flightMedians(leg.number) else null
        // Historical airport codes may have been reassigned since the flight.
        val (origin, destination) = zones(leg.airportIds) ?: return null
        val operation = if (plan) AeroDataBoxClient.Operation.DETAIL_PLAN else AeroDataBoxClient.Operation.DETAIL
        val items = client.numberItems(leg.number, leg.date, operation) ?: return null
        // Imports may have saved the delayed time as the schedule. Never guess between repeat legs.
        val candidates = items.filter { row ->
            row.text("number")?.filterNot(Char::isWhitespace).equals(leg.number, ignoreCase = true) &&
                row.path("departure").path("airport").text("iata").equals(leg.origin, ignoreCase = true) &&
                row.path("arrival").path("airport").text("iata").equals(leg.destination, ignoreCase = true) &&
                row.path("departure").time("scheduledTime")?.atZone(origin)?.toLocalDate() == leg.date
        }
        // Both absolute times and local service day must agree. Never choose between two plausible rows.
        val item = candidates.singleOrNull() ?: candidates.singleOrNull { row ->
            nearSchedule(row.path("departure").time("scheduledTime"), leg.expectedDeparture) &&
                nearSchedule(row.path("arrival").time("scheduledTime"), leg.expectedArrival)
        } ?: return null
        val status = when (item.text("status")?.uppercase()) {
            "CANCELED", "CANCELLED" -> "CANCELLED"
            "CANCELEDUNCERTAIN" -> "UNKNOWN_CANCELLATION"
            "DIVERTED" -> "DIVERTED"
            "RETURNED" -> "RETURNED"
            "ENROUTE", "APPROACHING", "DEPARTED" -> "DEPARTED"
            "ARRIVED", "LANDED" -> "ARRIVED"
            "BOARDING" -> "BOARDING"
            else -> null
        }
        val dep = item.path("departure")
        val arr = item.path("arrival")
        val start = dep.time("scheduledTime") ?: return null
        val end = arr.time("scheduledTime")
        if (end != null && end <= start) return null
        val now = client.observationTime()
        if (status in setOf("CANCELLED","DIVERTED")) return FlightDetailTimesDto(
            scheduledDeparture = start.local(origin), scheduledArrival = end?.local(destination),
            receivedAtUtc = now.toString(), operationalStatus = status)
        val takeoff = dep.time("runwayTime")?.takeIf { it <= now }
        val landing = arr.time("runwayTime")?.takeIf { it <= now }
        if (takeoff != null && landing != null && landing <= takeoff) return null
        val aircraft = item.path("aircraft")
        val filed = item.path("flightPlan").takeIf { plan && it.label("status") !in setOf("Cancelled", "Dropped") }
        return FlightDetailTimesDto(
            operationalStatus = status,
            providerDepartureUtc = start.toString(),
            radarMatch = when {
                !nearSchedule(start, leg.expectedDeparture) || !nearSchedule(end, leg.expectedArrival) -> "SCHEDULE"
                item.text("codeshareStatus").equals("IsCodeshared", true) -> "MARKETING"
                else -> "MATCH"
            },
            confirmedOperator = item.path("airline").label("iata", 2)?.uppercase()?.takeIf {
                item.text("codeshareStatus").equals("IsOperator", true) && it.matches(Regex("[A-Z0-9]{2}"))
            },
            departure = dep.station(leg.origin, true),
            arrival = arr.station(leg.destination, false),
            aircraftModel = aircraft.label("model"),
            registration = aircraft.label("reg", 20),
            modeS = aircraft.label("modeS", 6)?.takeIf { it.matches(Regex("[a-fA-F0-9]{6}")) },
            photo = aircraft.path("image").photoReference(),
            filedRoute = filed?.label("route", 2048),
            delaysAvailable = delays,
            scheduledDeparture = start.local(origin),
            receivedAtUtc = now.toString(),
            revisedDepartureUtc = (dep.time("revisedTime") ?: dep.time("predictedTime"))?.toString(),
            revisedArrivalUtc = (arr.time("revisedTime") ?: arr.time("predictedTime"))?.toString(),
            scheduledArrival = end?.local(destination),
            revisedDeparture = (dep.time("revisedTime") ?: dep.time("predictedTime"))?.local(origin),
            revisedArrival = (arr.time("revisedTime") ?: arr.time("predictedTime"))?.local(destination),
            runwayDeparture = takeoff?.local(origin),
            runwayArrival = landing?.local(destination),
            scheduledDepartureUtc = start.toString(),
            confirmedRunwayArrivalUtc = confirmedRunwayArrival(item, arr, landing, start, now)?.toString(),
        )
    }

    // A runwayTime can itself be an estimate according to the provider contract.
    // Require a terminal movement with live (not approximate) provenance and a
    // post-arrival provider update. Never substitute revisedTime or predictedTime.
    private fun confirmedRunwayArrival(
        item: JsonNode, arrival: JsonNode, landing: Instant?, start: Instant, now: Instant,
    ): Instant? {
        if (item.text("status")?.uppercase() !in setOf("ARRIVED", "LANDED")) return null
        // Jackson 3 JsonNode.map is scalar mapping, not iterable mapping.
        // Reject malformed elements instead of coercing arrays/objects.
        val qualities = arrival.path("quality").takeIf { it.isArray && it.all { node -> node.isString } }
            ?.values()?.map { it.asString().uppercase() }.orEmpty()
        if ("LIVE" !in qualities || "APPROXIMATE" in qualities) return null
        val updated = item.text("lastUpdatedUtc")?.let {
            runCatching { OffsetDateTime.parse(it.trim().replace(' ', 'T')).toInstant() }.getOrNull()
        } ?: return null
        return landing?.takeIf { it > start && it <= updated && updated <= now }
    }

    private fun Instant.local(zone: ZoneId) = atZone(zone).toLocalDateTime().toString()

    private fun JsonNode.text(name: String) = path(name).takeIf { it.isValueNode && !it.isNull }?.asString()

    private fun JsonNode.time(field: String): Instant? {
        val raw = path(field).text("utc") ?: return null
        return runCatching { OffsetDateTime.parse(raw.trim().replace(' ', 'T')).toInstant() }.getOrNull()
    }
}


internal fun nearSchedule(actual: Instant?, expected: Instant?): Boolean =
    actual != null && expected != null && java.time.Duration.between(actual, expected).abs() <= java.time.Duration.ofMinutes(10)
