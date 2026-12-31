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
        (departureDate?.let { parseIsoDate(it) == null || it.startsWith("0000") }
            ?: (timePrecision != "YEAR" || knownYear == null))

internal fun completeFlightDate(year: String, monthDay: String): String? =
    "$year-$monthDay".takeIf { year.length == 4 && year != "0000" && parseIsoDate(it) != null }

// Match the backend's historical draft representation. Only the precision is committed.
internal fun repairDraft(key: String, raw: String?, today: String): StoryFlightDraftDto {
    val precision = when (raw?.length) {
        4 -> "YEAR"
        7 -> "MONTH"
        else -> "DATE_ONLY"
    }
    val date = when (precision) {
        "YEAR" -> "$raw-01-01"
        "MONTH" -> "$raw-01"
        else -> raw
    }?.let { parseIsoDate(it)?.toString() }
    val monthDay = raw?.takeIf { it.length == 5 && it[2] == '-' }
    return StoryFlightDraftDto(
        clientKey = key, departureDate = date, timePrecision = precision,
        knownYear = raw?.toIntOrNull()?.takeIf { precision == "YEAR" },
        knownMonthDay = monthDay, yearUnknown = monthDay != null, dayUnknown = precision == "MONTH",
        dateUnknown = date == null && monthDay == null,
        status = if (date != null && date > today) "PLANNED" else "COMPLETED"
    )
}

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

internal fun StoryReconstructionDto.visibleMissingFlights() = missingFlights.filter { missing ->
    missing.journeyClientKey == null || journeys.any { it.clientKey == missing.journeyClientKey && it.included }
}

internal fun StoryReconstructionDto.hasMissingFlight() = visibleMissingFlights().any { !it.skipped }

internal fun StoryReconstructionDto.withAddedFlight(flight: StoryFlightDraftDto, missing: StoryMissingFlightDto?): StoryReconstructionDto {
    val departure = requireNotNull(flight.departureDate)
    val parent = missing?.journeyClientKey
    val current = if (parent == null) standaloneFlights else
        journeys.singleOrNull { it.clientKey == parent && it.included }?.flights ?: return this
    val position = missing?.sourceIndex
    val index = current.indexOfFirst { next ->
        val date = next.departureDate
        if (position != null && next.sourceIndex != null) requireNotNull(next.sourceIndex) > position
        else date != null && (date > departure || (date == departure && next.originAirportId == flight.destinationAirportId))
    }
    val flights = current.toMutableList()
    flights.add(if (index < 0) flights.size else index, flight.copy(sourceIndex = position))
    return copy(
        standaloneFlights = if (parent == null) flights else standaloneFlights,
        journeys = if (parent == null) journeys else journeys.map { if (it.clientKey == parent) it.copy(flights = flights) else it },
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
