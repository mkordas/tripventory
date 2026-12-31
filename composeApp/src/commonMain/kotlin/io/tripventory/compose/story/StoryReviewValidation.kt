package io.tripventory.compose.story

import io.tripventory.compose.explore.parseIsoDate
import io.tripventory.shared.api.StoryLegDraftDto
import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryFlightDraftDto
import io.tripventory.shared.api.StoryMissingFlightDto

internal fun offersJourneyPeriod(hasFlights: Boolean, hasVisits: Boolean, legs: List<StoryLegDraftDto>): Boolean {
    if (hasVisits) return true
    val hasFlight = hasFlights || legs.any { it.travelMode == "FLIGHT" }
    return !hasFlight || legs.any { it.travelMode != "FLIGHT" && it.travelMode != "UNKNOWN" }
}

// Keep historical month/year precision and independent overnight arrival dates.
internal val StoryFlightDraftDto.invalidFlightDate: Boolean
    get() = timePrecision.endsWith("_RANGE", ignoreCase = true) ||
        departureDate?.let { parseIsoDate(it) == null } == true

internal fun StoryReconstructionDto.hasInvalidFlightDate(): Boolean {
    fun invalid(flight: StoryFlightDraftDto) = flight.included && flight.invalidFlightDate
    return standaloneFlights.any(::invalid) || journeys.any { it.included && it.flights.any(::invalid) }
}

internal fun StoryReconstructionDto.hasUnresolvedSelectedVisit(): Boolean =
    (journeys.filter { it.included }.flatMap { it.visits } + standaloneVisits).any {
        it.included && (it.needsResolution || it.geoEntityId == null)
    }

internal val StoryFlightDraftDto.needsAirportChoice: Boolean
    get() = included && (
        (originAirportId == null && originOptions.isNotEmpty()) ||
            (destinationAirportId == null && destinationOptions.isNotEmpty())
        )

internal fun StoryReconstructionDto.hasPendingAirportChoice(): Boolean =
    standaloneFlights.any { it.needsAirportChoice } ||
        journeys.any { journey -> journey.included && journey.flights.any { it.needsAirportChoice } }

internal fun StoryReconstructionDto.hasMissingFlight() = missingFlights.isNotEmpty()

internal fun StoryReconstructionDto.withAddedFlight(flight: StoryFlightDraftDto, missing: StoryMissingFlightDto?): StoryReconstructionDto {
    val departure = requireNotNull(flight.departureDate)
    val index = standaloneFlights.indexOfFirst { next ->
        val date = next.departureDate
        date != null && (date > departure || (date == departure && next.originAirportId == flight.destinationAirportId))
    }
    val flights = standaloneFlights.toMutableList()
    flights.add(if (index < 0) flights.size else index, flight)
    return copy(
        standaloneFlights = flights,
        missingFlights = if (missing == null) missingFlights else missingFlights.filterNot { it.clientKey == missing.clientKey }
    )
}

// Only label directions when two dated groups actually form a connected round trip.
internal fun List<StoryFlightDraftDto>.roundTripSplit(): Int? {
    if (size < 2 || any { !it.included || it.originAirportId == null || it.destinationAirportId == null ||
            it.departureDate == null || it.timePrecision !in listOf("DATE_ONLY", "EXACT_INSTANT") }) return null
    if (first().originAirportId != last().destinationAirportId ||
        zipWithNext().any { (a, b) -> a.destinationAirportId != b.originAirportId }) return null
    val split = indexOfFirst { it.departureDate != first().departureDate }
    if (split < 1 || requireNotNull(this[split].departureDate) <= requireNotNull(first().departureDate)) return null
    return split.takeIf { drop(split).all { it.departureDate == this[split].departureDate } }
}
