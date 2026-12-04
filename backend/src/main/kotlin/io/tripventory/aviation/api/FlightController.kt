package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightSearchService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.identity.CurrentUserProvider
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights")
class FlightController(
    private val flightSearch: FlightSearchService,
    private val flightSelection: FlightSelectionService,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping("/search")
    fun search(@Valid @RequestBody request: FlightSearchRequest): List<FlightCandidateResponse> {
        val date = runCatching { LocalDate.parse(request.departureDate) }
            .getOrElse { throw IllegalArgumentException("Departure date is not a valid calendar date") }
        val criteria = FlightSearchCriteria(request.originIata.uppercase(), request.destinationIata.uppercase(), date)
        return flightSearch.search(criteria).map { it.toResponse() }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun select(@Valid @RequestBody request: SelectFlightRequest): FlightActivityResponse =
        flightSelection.select(currentUser.requireUserId(), request.providerCode, request.candidateId).toResponse()

    @GetMapping
    fun list(): List<FlightActivityResponse> = flightSelection.list(currentUser.requireUserId()).map { it.toResponse() }
}

data class FlightSearchRequest(
    @field:NotBlank
    @field:Pattern(regexp = "(?i)[a-z0-9]{3}", message = "Origin must be a three-character IATA code")
    val originIata: String,
    @field:NotBlank
    @field:Pattern(regexp = "(?i)[a-z0-9]{3}", message = "Destination must be a three-character IATA code")
    val destinationIata: String,
    @field:NotBlank
    @field:Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "Departure date must use YYYY-MM-DD")
    val departureDate: String
)

data class SelectFlightRequest(
    @field:NotBlank val providerCode: String,
    @field:NotBlank val candidateId: String
)

data class FlightTimeResponse(
    val localDateTime: String,
    val timeZoneId: String,
    val utcOffset: String,
    val instantUtc: String
)

data class FlightCandidateResponse(
    val providerCode: String,
    val candidateId: String,
    val flightNumber: String,
    val marketingCarrierCode: String?,
    val operatingCarrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val scheduledDeparture: FlightTimeResponse,
    val scheduledArrival: FlightTimeResponse,
    val aircraftTypeCode: String?,
    val dataQualityLabel: String
)

data class FlightActivityResponse(
    val id: UUID,
    val status: String,
    val flight: FlightCandidateResponse,
    val createdAt: String,
    val rowVersion: Long,
    val actualDeparture: FlightTimeResponse?,
    val actualArrival: FlightTimeResponse?,
    val actualAircraftRegistration: String?,
    val actualDestinationIata: String?
)

private fun FlightTime.toResponse() = FlightTimeResponse(
    localDateTime.toString(), zoneId.id, offset.id, instant.toString()
)

private fun FlightCandidate.toResponse() = FlightCandidateResponse(
    providerCode, candidateId, flightNumber, marketingCarrierCode, operatingCarrierCode,
    originIata, destinationIata, scheduledDeparture.toResponse(), scheduledArrival.toResponse(),
    aircraftTypeCode, dataQualityLabel
)

private fun FlightActivity.toResponse() = FlightActivityResponse(
    id, status.name, candidate.toResponse(), createdAt.toString(), rowVersion,
    actualDeparture?.toResponse(), actualArrival?.toResponse(), actualAircraftRegistration, actualDestinationIata
)
