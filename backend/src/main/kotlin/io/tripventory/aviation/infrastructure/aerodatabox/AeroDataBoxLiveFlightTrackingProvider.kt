package io.tripventory.aviation.infrastructure.aerodatabox

import io.tripventory.aviation.application.LiveFlightLookupContext
import io.tripventory.aviation.application.LiveFlightObservation
import io.tripventory.aviation.application.LiveFlightTrackingProvider
import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.shared.api.BoardRadarDto
import java.time.LocalDate
import tools.jackson.databind.JsonNode
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime

/**
 * AeroDataBox live tracking adapter reusing the shared [AeroDataBoxClient] quota,
 * pacing, circuit breaker, bulkhead and Micrometer metrics.
 */
class AeroDataBoxLiveFlightTrackingProvider(
    private val client: AeroDataBoxClient,
    override val automaticRefresh: Boolean = false
) : LiveFlightTrackingProvider {
    override val providerCode: String = "AERODATABOX"
    override val enabled: Boolean = true

    override fun fetch(context: LiveFlightLookupContext): LiveFlightObservation? {
        val item = matchingItem(context.key, context.departureLocalDate, context.scheduledDepartureAt) ?: return null
        return mapObservation(item, context.key.destinationIata)
    }

    internal fun boardRadar(key: LiveFlightKey, date: LocalDate): BoardRadarDto? {
        val item = matchingItem(key, date, key.scheduledDepartureAt) ?: return null
        val point = mapObservation(item, key.destinationIata)
        fun local(side: String) = listOf("revisedTime", "predictedTime", "estimatedTime")
            .firstNotNullOfOrNull { text(item.path(side).path(it), "local") }
        return BoardRadarDto(
            refreshedAt = Instant.now().toString(), status = point.operationalStatus,
            departureLocal = local("departure"), arrivalLocal = local("arrival"),
            departureGate = text(item.path("departure"), "gate"), arrivalGate = text(item.path("arrival"), "gate"),
            aircraft = point.aircraftRegistration, diversion = point.actualDestinationIata,
            observedAt = point.observedAt?.toString(), latitude = point.latitude, longitude = point.longitude,
            heading = point.headingDegrees?.takeIf { it in 0.0..360.0 }, altitudeMeters = point.altitudeMeters,
            speedKmh = point.groundSpeedKmh?.takeIf { it >= 0 },
            automaticRefresh = automaticRefresh,
            sourceCode = "AeroDataBox"
        )
    }

    private fun matchingItem(key: LiveFlightKey, date: LocalDate, scheduledAt: Instant): JsonNode? {
        val number = key.flightNumber.filterNot(Char::isWhitespace)
        val response = client.get(
            operation = AeroDataBoxClient.Operation.LIVE_TRACKING,
            validate = { it == null || it.isArray || it.path("items").isArray },
            waitForPacing = false,
            journeyLegKey = key.cacheKey()
        ) { builder ->
            builder.path("/flights/number/{number}/{date}")
                .queryParam("dateLocalRole", "Departure")
                .queryParam("withAircraftImage", false)
                .queryParam("withLocation", true)
                .queryParam("withFlightPlan", false)
                .build(number, date.toString())
        }
        val items = response?.takeIf(JsonNode::isArray)
            ?: response?.path("items")?.takeIf(JsonNode::isArray)
            ?: return null

        val candidates = (0 until items.size()).mapNotNull { index ->
            val item = items.get(index)
            val number = text(item, "number")?.filterNot(Char::isWhitespace)
            if (!number.equals(key.flightNumber.filterNot(Char::isWhitespace), ignoreCase = true)) return@mapNotNull null
            val departure = item.path("departure")
            val origin = text(departure.path("airport"), "iata")
            if (!origin.equals(key.originIata, ignoreCase = true)) return@mapNotNull null
            val destination = text(item.path("arrival").path("airport"), "iata")
            val explicitDiversion = text(item, "status").equals("DIVERTED", ignoreCase = true)
            if (destination == null || (!destination.equals(key.destinationIata, ignoreCase = true) && !explicitDiversion)) {
                return@mapNotNull null
            }
            val scheduled = parseInstant(text(departure.path("scheduledTime"), "utc")) ?: return@mapNotNull null
            val difference = Duration.between(scheduledAt, scheduled).abs()
            // Compare scheduled times, not delay estimates. A large discrepancy can be a different same-day leg.
            if (difference > Duration.ofMinutes(15)) return@mapNotNull null
            item to difference
        }.sortedBy { it.second }
        val nearest = candidates.firstOrNull() ?: return null
        // Equal-distance compatible records do not identify a unique flight.
        return nearest.first.takeUnless { candidates.getOrNull(1)?.second == nearest.second }
    }

    private fun mapObservation(item: JsonNode, scheduledDestinationIata: String): LiveFlightObservation {
        val location = item.path("location")
        val lat = doubleOrNull(location, "lat")?.takeIf { it in -90.0..90.0 }
        val lon = doubleOrNull(location, "lon")?.takeIf { it in -180.0..180.0 }
        val altMeters = doubleOrNull(location.path("altitude"), "meter")?.toInt()
            ?: doubleOrNull(location.path("pressureAltitude"), "meter")?.toInt()
            ?: doubleOrNull(location.path("altitude"), "feet")?.let { (it * 0.3048).toInt() }
        val speedKmh = doubleOrNull(location.path("groundSpeed"), "kmPerHour")?.toInt()
            ?: doubleOrNull(location.path("groundSpeed"), "knots")?.let { (it * 1.852).toInt() }
        val headingDeg = doubleOrNull(location.path("track"), "deg")
            ?: doubleOrNull(location.path("trueTrack"), "deg")
            ?: doubleOrNull(location, "heading")
        val verticalMps = doubleOrNull(location.path("vSpeed"), "meterPerSecond")
            ?: doubleOrNull(location.path("vSpeed"), "feetPerMinute")?.let { it * 0.00508 }
        val observedAt = parseInstant(text(location, "reportedAtUtc"))

        val departure = item.path("departure")
        val arrival = item.path("arrival")
        val revisedDep = parseInstant(text(departure.path("revisedTime"), "utc"))
        val revisedArr = parseInstant(text(arrival.path("revisedTime"), "utc"))
            ?: parseInstant(text(arrival.path("predictedTime"), "utc"))
        val runwayDep = parseInstant(text(departure.path("runwayTime"), "utc"))
        val runwayArr = parseInstant(text(arrival.path("runwayTime"), "utc"))
        val status = text(item, "status")?.uppercase()
        val reportedArrIata = text(arrival.path("airport"), "iata")?.uppercase()
        val actualDestination = if (status == "DIVERTED" && reportedArrIata != null && !reportedArrIata.equals(scheduledDestinationIata, ignoreCase = true)) {
            reportedArrIata
        } else {
            null
        }
        val registration = text(item.path("aircraft"), "reg")?.uppercase()

        return LiveFlightObservation(
            providerCode = providerCode,
            operationalStatus = status,
            latitude = if (lat != null && lon != null) lat else null,
            longitude = if (lat != null && lon != null) lon else null,
            altitudeMeters = altMeters,
            groundSpeedKmh = speedKmh,
            headingDegrees = headingDeg,
            verticalSpeedMps = verticalMps,
            observedAt = observedAt,
            revisedDepartureAt = revisedDep,
            revisedArrivalAt = revisedArr,
            runwayDepartureAt = runwayDep,
            runwayArrivalAt = runwayArr,
            actualDestinationIata = actualDestination,
            aircraftRegistration = registration
        )
    }

    private fun parseInstant(raw: String?): Instant? {
        if (raw.isNullOrBlank()) return null
        val normalized = raw.trim().replace(' ', 'T')
        return runCatching { OffsetDateTime.parse(normalized).toInstant() }.getOrNull()
            ?: runCatching { Instant.parse(normalized) }.getOrNull()
    }

    private fun text(node: JsonNode, field: String): String? =
        node.path(field).takeIf { !it.isMissingNode && !it.isNull && it.isValueNode }?.asString()?.takeIf(String::isNotBlank)

    private fun doubleOrNull(node: JsonNode, field: String): Double? {
        val child = node.path(field)
        if (child.isMissingNode || child.isNull || !child.isValueNode) return null
        return if (child.isNumber) child.asDouble().takeIf(Double::isFinite)
        else child.asString()?.toDoubleOrNull()?.takeIf(Double::isFinite)
    }
}
