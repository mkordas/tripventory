package io.tripventory.compose

import io.tripventory.shared.api.AirportDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.domain.AirportOption
import io.tripventory.shared.domain.FlightOption
import io.tripventory.shared.domain.SavedFlightOption

internal fun AirportDto.toOption(): AirportOption? = iataCode
    ?.takeIf { it.matches(Regex("[A-Z0-9]{3}")) }
    ?.let { AirportOption(it, name, cityName, countryName) }
internal fun FlightCandidateDto.toOption(strings: UiStrings) = FlightOption(
    providerCode, candidateId, flightNumber,
    "$originIata · ${strings.dateTime(scheduledDeparture.localDateTime)} ${scheduledDeparture.timeZoneId}",
    "$destinationIata · ${strings.dateTime(scheduledArrival.localDateTime)} ${scheduledArrival.timeZoneId}",
    dataQualityLabel, originIata, destinationIata
)
internal fun FlightActivityDto.toSavedOption() = SavedFlightOption(
    id = id,
    flightNumber = flight.flightNumber,
    routeLabel = "${flight.originIata} → ${flight.destinationIata}",
    status = status,
    rowVersion = rowVersion,
    departureZone = flight.scheduledDeparture.timeZoneId,
    arrivalZone = flight.scheduledArrival.timeZoneId,
    actualDepartureLocal = actualDeparture?.localDateTime,
    actualDepartureOffset = actualDeparture?.utcOffset,
    actualArrivalLocal = actualArrival?.localDateTime,
    actualArrivalOffset = actualArrival?.utcOffset,
    actualAircraftRegistration = actualAircraftRegistration,
    actualDestinationIata = actualDestinationIata,
    scheduledDepartureLocal = flight.scheduledDeparture.localDateTime,
    scheduledArrivalLocal = flight.scheduledArrival.localDateTime,
    scheduledDestinationIata = flight.destinationIata,
    aircraftTypeCode = flight.aircraftTypeCode,
    actualDepartureZone = actualDeparture?.timeZoneId,
    actualArrivalZone = actualArrival?.timeZoneId,
    departureSource = provenance.actualDeparture,
    arrivalSource = provenance.actualArrival,
    aircraftSource = provenance.aircraftRegistration,
    destinationSource = provenance.actualDestination,
    manualCorrectionAt = manualCorrectionAt,
    originIata = flight.originIata,
    destinationIata = flight.destinationIata,
    scheduledDepartureOffset = flight.scheduledDeparture.utcOffset,
    scheduledArrivalOffset = flight.scheduledArrival.utcOffset,
    scheduledDepartureInstant = flight.scheduledDeparture.instantUtc,
    scheduledArrivalInstant = flight.scheduledArrival.instantUtc,
    carrierCode = flight.marketingCarrierCode ?: flight.operatingCarrierCode
)
