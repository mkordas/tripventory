package io.tripventory.compose.story

import io.tripventory.shared.api.StoryReconstructionDto
import io.tripventory.shared.api.StoryFlightDraftDto

internal fun StoryReconstructionDto.hasUnresolvedSelectedVisit(): Boolean =
    (journeys.filter { it.included }.flatMap { it.visits } + standaloneVisits).any {
        it.included && (it.needsResolution || it.geoEntityId == null)
    }

// The reconstruction service represents an unresolved airport pair as “from → to”.
internal fun String.isMissingFlight(): Boolean =
    split(" → ").let { it.size == 2 && it.all(String::isNotBlank) }

internal fun StoryReconstructionDto.hasMissingFlight() = unresolvedMentions.any { it.isMissingFlight() }

internal fun StoryReconstructionDto.withAddedFlight(flight: StoryFlightDraftDto, missing: String?): StoryReconstructionDto {
    val departure = requireNotNull(flight.departureDate)
    val index = standaloneFlights.indexOfFirst { next ->
        val date = next.departureDate
        date != null && (date > departure || (date == departure && next.originAirportId == flight.destinationAirportId))
    }
    val flights = standaloneFlights.toMutableList()
    flights.add(if (index < 0) flights.size else index, flight)
    return copy(
        standaloneFlights = flights,
        unresolvedMentions = if (missing == null) unresolvedMentions else unresolvedMentions - missing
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
