package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightTimelinePage
import io.tripventory.aviation.application.FlightTimelineProvenance
import io.tripventory.aviation.application.FlightTimelineRecord
import io.tripventory.aviation.application.FlightTimelineService
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.FlightTimelineEntryDto
import io.tripventory.shared.api.FlightTimelinePageDto
import io.tripventory.shared.api.FlightTimelineProvenanceDto
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/v1/flights/timeline")
class FlightTimelineController(
    private val timelineService: FlightTimelineService,
    private val currentUser: CurrentUserProvider
) {
    @GetMapping
    fun timeline(
        @RequestParam(name = "page", defaultValue = "0") page: Int,
        @RequestParam(name = "size", defaultValue = "20") size: Int,
        @RequestParam(name = "year", required = false) year: Int?,
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestParam(name = "airline", required = false) airline: String?,
        @RequestParam(name = "airport", required = false) airport: String?,
        @RequestParam(name = "status", required = false) status: String?
    ): FlightTimelinePageDto = timelineService.timeline(
        userId = currentUser.requireUserId(),
        page = page,
        size = size,
        year = year,
        requestedTimeZone = timeZone,
        airline = airline,
        airport = airport,
        status = status
    ).toDto()
}

private fun FlightTimelinePage.toDto() = FlightTimelinePageDto(
    items = items.map { it.toDto() },
    page = page,
    pageSize = pageSize,
    totalCount = totalCount,
    hasNext = hasNext,
    timeZoneId = timeZoneId,
    availableYears = facets.years,
    availableAirlines = facets.airlines,
    availableAirports = facets.airports
)

private fun FlightTimelineRecord.toDto() = FlightTimelineEntryDto(
    id = id.toString(),
    status = status.name,
    flightNumber = flightNumber,
    marketingCarrierCode = marketingCarrierCode,
    operatingCarrierCode = operatingCarrierCode,
    originIata = originIata,
    destinationIata = destinationIata,
    actualDestinationIata = actualDestinationIata,
    scheduledDeparture = scheduledDeparture.toDto(),
    scheduledArrival = scheduledArrival.toDto(),
    actualDeparture = actualDeparture?.toDto(),
    actualArrival = actualArrival?.toDto(),
    aircraftTypeCode = aircraftTypeCode,
    actualAircraftRegistration = actualAircraftRegistration,
    effectiveDepartureDateLocal = effectiveDepartureDateLocal(),
    provenance = provenance.toDto(),
    createdAt = createdAt.toString(),
    rowVersion = rowVersion
)

private fun FlightTime.toDto() = FlightTimeDto(
    localDateTime = localDateTime.toString(),
    timeZoneId = zoneId.id,
    utcOffset = offset.id,
    instantUtc = instant.toString()
)

private fun FlightTimelineProvenance.toDto() = FlightTimelineProvenanceDto(
    scheduleSource = scheduleSource,
    dataQualityLabel = dataQualityLabel,
    actualDepartureSource = actualDepartureSource,
    actualArrivalSource = actualArrivalSource,
    aircraftSource = aircraftSource,
    actualDestinationSource = actualDestinationSource,
    manualCorrectionAt = manualCorrectionAt?.toString()
)
