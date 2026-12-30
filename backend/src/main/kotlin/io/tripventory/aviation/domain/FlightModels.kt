package io.tripventory.aviation.domain

import io.tripventory.shared.domain.FlightSearchQuery
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class FlightStatus { PLANNED, COMPLETED, CANCELLED, DIVERTED, UNCONFIRMED }
enum class FlightDataSource { PROVIDER, CSV_IMPORT, MANUAL_USER }

data class TimeWindow(val start: Instant, val end: Instant) {
    init { require(start.isBefore(end)) { "Time window start must be before end" } }
}

data class FlightSearchCriteria(val originIata: String, val destinationIata: String, val departureDate: LocalDate) {
    init {
        FlightSearchQuery(originIata, destinationIata, departureDate.toString())
    }
}

data class FlightCandidate(
    val providerCode: String,
    val candidateId: String,
    /** Blank when unknown (stored as NULL). */
    val flightNumber: String,
    val marketingCarrierCode: String?,
    val operatingCarrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val scheduledDeparture: FlightTime,
    val scheduledArrival: FlightTime,
    val aircraftTypeCode: String?,
    val dataQualityLabel: String
) {
    init {
        require(providerCode.isNotBlank())
        require(candidateId.isNotBlank())
        require(originIata.matches(Regex("[A-Z0-9]{3}")))
        require(destinationIata.matches(Regex("[A-Z0-9]{3}")))
        require(originIata != destinationIata)
        require(scheduledDeparture.instant.isBefore(scheduledArrival.instant))
    }

    fun window() = TimeWindow(scheduledDeparture.instant, scheduledArrival.instant)
    fun localDepartureDate() = scheduledDeparture.localDateTime.toLocalDate()
}

data class FlightActivity(
    val id: UUID,
    val userId: UUID,
    val candidate: FlightCandidate,
    val status: FlightStatus,
    val createdAt: Instant,
    val actualDeparture: FlightTime? = null,
    val actualArrival: FlightTime? = null,
    val actualAircraftRegistration: String? = null,
    val actualDestinationIata: String? = null,
    val rowVersion: Long = 0,
    val provenance: FlightFieldProvenance = FlightFieldProvenance(),
    val manualCorrectionAt: Instant? = null
)

/** Origin of each user-visible actual value: PROVIDER, CSV_IMPORT or MANUAL_USER; null when no actual value exists. */
data class FlightFieldProvenance(
    val actualDeparture: String? = null,
    val actualArrival: String? = null,
    val aircraftRegistration: String? = null,
    val actualDestination: String? = null
)
