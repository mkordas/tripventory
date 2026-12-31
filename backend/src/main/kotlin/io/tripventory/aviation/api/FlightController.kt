package io.tripventory.aviation.api

import io.tripventory.aviation.application.FlightFirstTimeService
import io.tripventory.aviation.application.FlightHistoryReadService
import io.tripventory.aviation.application.FlightSearchService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.application.FlightStatisticsService
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.aviation.application.ManualFlightCommand
import io.tripventory.aviation.application.ManualFlightMoment
import io.tripventory.aviation.domain.DateOnlyFlight
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.identity.CurrentUserProvider
import io.tripventory.shared.domain.FlightDistanceMethodology
import io.tripventory.shared.domain.FlightPeriodStatistics
import io.tripventory.shared.domain.FlightStatisticsSummary
import jakarta.validation.Valid
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.time.LocalDate
import java.util.UUID

@RestController
@RequestMapping("/api/v1/flights")
class FlightController(
    private val flightSearch: FlightSearchService,
    private val flightSelection: FlightSelectionService,
    private val manualFlights: ManualFlightService,
    private val flightStatistics: FlightStatisticsService,
    private val flightHistory: FlightHistoryReadService,
    private val currentUser: CurrentUserProvider
) {
    @PostMapping("/search")
    fun search(@Valid @RequestBody request: FlightSearchRequest): List<FlightCandidateResponse> {
        val date = runCatching { LocalDate.parse(request.departureDate) }
            .getOrElse { throw IllegalArgumentException("Departure date is not a valid calendar date") }
        val criteria = FlightSearchCriteria(request.originIata.uppercase(), request.destinationIata.uppercase(), date)
        return flightSearch.search(criteria).map { it.toResponse() }
    }

    /** Finds the legs of a flight number on a date, e.g. LH1363 on 2027-06-15, from the real schedule source. */
    @PostMapping("/search-by-number")
    fun searchByNumber(@Valid @RequestBody request: FlightNumberSearchRequest): List<FlightCandidateResponse> {
        val date = runCatching { LocalDate.parse(request.departureDate) }
            .getOrElse { throw IllegalArgumentException("Departure date is not a valid calendar date") }
        return flightSearch.searchByNumber(request.flightNumber, date).map { it.toResponse() }
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun select(@Valid @RequestBody request: SelectFlightRequest): FlightActivityResponse =
        flightSelection.select(currentUser.requireUserId(), request.providerCode, request.candidateId).toResponse()

    /** Adds a flight typed in by the user. Idempotent by `clientMutationId`: 201 when created, 200 when the same request is replayed. */
    @PostMapping("/manual")
    fun createManual(@Valid @RequestBody request: ManualFlightRequest): ResponseEntity<Any> {
        val result = manualFlights.create(currentUser.requireUserId(), request.toCommand())
        val body: Any = result.activity?.toResponse() ?: result.dateOnly!!.toResponse()
        return ResponseEntity.status(if (result.created) HttpStatus.CREATED else HttpStatus.OK).body(body)
    }

    @GetMapping
    fun list(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?): List<FlightActivityResponse> {
        val userId = currentUser.requireUserId()
        return flightHistory.list(userId, acceptLanguage).map { (flight, marks) -> flight.toResponse().withMarks(marks) }
    }

    /** Historical flights saved with dates only (no times, optional number); listed apart so a timed row never carries invented times. */
    @GetMapping("/date-only")
    fun listDateOnly(@RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String? = null): List<DateOnlyFlightResponse> {
        val userId = currentUser.requireUserId()
        return flightHistory.listDateOnly(userId, acceptLanguage).map { (flight, marks) -> flight.toResponse(marks) }
    }

    @GetMapping("/{flightId}")
    fun detail(
        @PathVariable flightId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): FlightActivityResponse {
        val userId = currentUser.requireUserId()
        val (flight, marks) = flightHistory.detail(userId, flightId, acceptLanguage)
        return flight.toResponse().withMarks(marks)
    }

    @GetMapping("/statistics")
    fun statistics(
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestParam(name = "year", required = false) year: Int?
    ): FlightStatisticsResponse = flightStatistics.summarize(currentUser.requireUserId(), timeZone, year).toResponse()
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

data class FlightNumberSearchRequest(
    @field:NotBlank
    @field:Pattern(regexp = "(?i)\\s*[a-z0-9]{2}\\s?[0-9]{1,4}[a-z]?\\s*", message = "Flight number must be an airline code followed by digits")
    val flightNumber: String,
    @field:NotBlank
    @field:Pattern(regexp = "\\d{4}-\\d{2}-\\d{2}", message = "Departure date must use YYYY-MM-DD")
    val departureDate: String
)

data class SelectFlightRequest(
    @field:NotBlank val providerCode: String,
    @field:NotBlank val candidateId: String
)

data class ManualFlightMomentRequest(
    @field:NotBlank val localDateTime: String,
    val utcOffset: String? = null
) {
    fun toMoment() = ManualFlightMoment(localDateTime, utcOffset)
}

/** The flight itself, shared by the REST endpoint and the offline sync mutation. */
data class ManualFlightBody(
    @field:Size(max = 12) val flightNumber: String? = null,
    @field:NotBlank @field:Pattern(regexp = "(?i)[a-z0-9]{3}", message = "Origin must be a three-character IATA code") val originIata: String,
    @field:NotBlank @field:Pattern(regexp = "(?i)[a-z0-9]{3}", message = "Destination must be a three-character IATA code") val destinationIata: String,
    @field:Valid val departure: ManualFlightMomentRequest? = null,
    @field:Valid val arrival: ManualFlightMomentRequest? = null,
    @field:NotBlank val status: String,
    /** EXACT_INSTANT (default), DATE_ONLY, MONTH or YEAR. */
    val timePrecision: String = "EXACT_INSTANT",
    @field:Size(max = 3) val carrierCode: String? = null,
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val excludeFromRecurringSharing: Boolean = false,
) {
    fun toCommand(clientMutationId: UUID): ManualFlightCommand {
        val parsed = runCatching { FlightStatus.valueOf(status.uppercase()) }
            .getOrElse { throw IllegalArgumentException("Status must be PLANNED or COMPLETED") }
        val precision = runCatching { FlightTimePrecision.valueOf(timePrecision.uppercase()) }
            .getOrElse { throw IllegalArgumentException("Time precision must be EXACT_INSTANT, DATE_ONLY, MONTH or YEAR") }
        return ManualFlightCommand(
            clientMutationId = clientMutationId,
            flightNumber = flightNumber,
            originIata = originIata,
            destinationIata = destinationIata,
            departure = departure?.toMoment(),
            arrival = arrival?.toMoment(),
            status = parsed,
            timePrecision = precision,
            carrierCode = carrierCode,
            departureSpanStart = departureSpanStart,
            departureSpanEnd = departureSpanEnd,
            excludeFromRecurringSharing = excludeFromRecurringSharing,
        )
    }
}

data class ManualFlightRequest(
    val clientMutationId: UUID,
    @field:Valid val flight: ManualFlightBody
) {
    fun toCommand() = flight.toCommand(clientMutationId)
}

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
    val actualDestinationIata: String?,
    val provenance: FlightFieldProvenanceResponse = FlightFieldProvenanceResponse(),
    val manualCorrectionAt: String? = null,
    val timePrecision: String = "EXACT_INSTANT",
    /** `★` (TV-215): countries this flight's stay landing reached for the first time in the user's whole history. */
    val firstTimeCountries: List<String> = emptyList(),
    /** `★` (TV-215): this flight was the earliest to touch a RARE-or-rarer or VAULTED airport. */
    val firstTimeAirport: Boolean = false
)

private fun FlightActivityResponse.withMarks(marks: FlightFirstTimeService.Marks?): FlightActivityResponse =
    if (marks == null) this else copy(firstTimeCountries = marks.firstTimeCountries, firstTimeAirport = marks.firstTimeAirport)

data class FlightFieldProvenanceResponse(
    val actualDeparture: String? = null,
    val actualArrival: String? = null,
    val aircraftRegistration: String? = null,
    val actualDestination: String? = null
)

data class FlightDistanceMethodologyResponse(
    val methodCode: String,
    val earthRadiusKm: Double,
    val unit: String,
    val actualFlownGpsDistance: Boolean,
    val coordinateSource: String,
    val yearAttributionPolicy: String,
    val divertedRoutePolicy: String
)

data class FlightPeriodStatisticsResponse(
    val completedFlightCount: Int,
    val completedOnScheduledRouteCount: Int,
    val divertedFlightCount: Int,
    val plannedFlightCount: Int,
    val unconfirmedFlightCount: Int,
    val cancelledFlightCount: Int,
    val flownDistanceKm: Double,
    val plannedDistanceKm: Double,
    val unconfirmedDistanceKm: Double,
    val flownSegmentsWithDistance: Int,
    val flownSegmentsMissingCoordinates: Int,
    val plannedSegmentsWithDistance: Int,
    val plannedSegmentsMissingCoordinates: Int,
    val unconfirmedSegmentsWithDistance: Int,
    val unconfirmedSegmentsMissingCoordinates: Int,
    val partialFlownDistance: Boolean
)

data class MonthlyFlightActivityResponse(
    val month: Int,
    val completedFlightCount: Int,
    val divertedFlightCount: Int,
    val plannedFlightCount: Int,
    val unconfirmedFlightCount: Int,
    val cancelledFlightCount: Int,
    val flownDistanceKm: Double,
    val flownSegmentsMissingCoordinates: Int,
    val partialFlownDistance: Boolean
)

data class FlightStatisticsResponse(
    val referenceYear: Int,
    val timeZoneId: String,
    val currentYear: FlightPeriodStatisticsResponse,
    val allTime: FlightPeriodStatisticsResponse,
    val methodology: FlightDistanceMethodologyResponse,
    val monthlyActivity: List<MonthlyFlightActivityResponse>,
    val availableYears: List<Int>
)

private fun FlightTime.toResponse() = FlightTimeResponse(
    localDateTime.toString(), zoneId.id, offset.id, instant.toString()
)

internal fun FlightCandidate.toResponse() = FlightCandidateResponse(
    providerCode, candidateId, flightNumber, marketingCarrierCode, operatingCarrierCode,
    originIata, destinationIata, scheduledDeparture.toResponse(), scheduledArrival.toResponse(),
    aircraftTypeCode, dataQualityLabel
)

/** A historical untimed flight (`DATE_ONLY`, `MONTH` or `YEAR`): no times, zones or instants are ever invented. */
data class DateOnlyFlightResponse(
    val id: UUID,
    val status: String,
    val timePrecision: String,
    val flightNumber: String?,
    val carrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val departureDate: String?,
    val arrivalDate: String?,
    val createdAt: String,
    val departureSpanStart: String? = null,
    val departureSpanEnd: String? = null,
    val actualDestinationIata: String? = null,
    val rowVersion: Long = 0,
    val firstTimeCountries: List<String> = emptyList(),
)

private fun DateOnlyFlight.toResponse(firstTimeCountries: List<String> = emptyList()) = DateOnlyFlightResponse(
    id = id,
    status = status.name,
    timePrecision = timePrecision.name,
    flightNumber = flightNumber,
    carrierCode = carrierCode,
    originIata = originIata,
    destinationIata = destinationIata,
    departureDate = departureDate?.toString(),
    arrivalDate = arrivalDate?.toString(),
    createdAt = createdAt.toString(),
    departureSpanStart = departureSpanStart?.toString(),
    departureSpanEnd = departureSpanEnd?.toString(),
    actualDestinationIata = actualDestinationIata,
    rowVersion = rowVersion,
    firstTimeCountries = firstTimeCountries,
)

private fun FlightActivity.toResponse() = FlightActivityResponse(
    id, status.name, candidate.toResponse(), createdAt.toString(), rowVersion,
    actualDeparture?.toResponse(), actualArrival?.toResponse(), actualAircraftRegistration, actualDestinationIata,
    FlightFieldProvenanceResponse(
        provenance.actualDeparture, provenance.actualArrival, provenance.aircraftRegistration, provenance.actualDestination
    ),
    manualCorrectionAt?.toString()
)

private fun FlightPeriodStatistics.toResponse() = FlightPeriodStatisticsResponse(
    completedFlightCount = completedFlightCount,
    completedOnScheduledRouteCount = completedOnScheduledRouteCount,
    divertedFlightCount = divertedFlightCount,
    plannedFlightCount = plannedFlightCount,
    unconfirmedFlightCount = unconfirmedFlightCount,
    cancelledFlightCount = cancelledFlightCount,
    flownDistanceKm = flownDistanceKm,
    plannedDistanceKm = plannedDistanceKm,
    unconfirmedDistanceKm = unconfirmedDistanceKm,
    flownSegmentsWithDistance = flownSegmentsWithDistance,
    flownSegmentsMissingCoordinates = flownSegmentsMissingCoordinates,
    plannedSegmentsWithDistance = plannedSegmentsWithDistance,
    plannedSegmentsMissingCoordinates = plannedSegmentsMissingCoordinates,
    unconfirmedSegmentsWithDistance = unconfirmedSegmentsWithDistance,
    unconfirmedSegmentsMissingCoordinates = unconfirmedSegmentsMissingCoordinates,
    partialFlownDistance = isPartialFlownDistance
)

private fun FlightDistanceMethodology.toResponse() = FlightDistanceMethodologyResponse(
    methodCode = methodCode,
    earthRadiusKm = earthRadiusKm,
    unit = unit,
    actualFlownGpsDistance = isActualFlownGpsDistance,
    coordinateSource = coordinateSource,
    yearAttributionPolicy = yearAttributionPolicy,
    divertedRoutePolicy = divertedRoutePolicy
)

private fun io.tripventory.shared.domain.MonthlyFlightActivity.toResponse() = MonthlyFlightActivityResponse(
    month = month,
    completedFlightCount = completedFlightCount,
    divertedFlightCount = divertedFlightCount,
    plannedFlightCount = plannedFlightCount,
    unconfirmedFlightCount = unconfirmedFlightCount,
    cancelledFlightCount = cancelledFlightCount,
    flownDistanceKm = flownDistanceKm,
    flownSegmentsMissingCoordinates = flownSegmentsMissingCoordinates,
    partialFlownDistance = isPartialFlownDistance
)

private fun FlightStatisticsSummary.toResponse() = FlightStatisticsResponse(
    referenceYear = referenceYear,
    timeZoneId = timeZoneId,
    currentYear = currentYear.toResponse(),
    allTime = allTime.toResponse(),
    methodology = methodology.toResponse(),
    monthlyActivity = monthlyActivity.map { it.toResponse() },
    availableYears = availableYears
)
