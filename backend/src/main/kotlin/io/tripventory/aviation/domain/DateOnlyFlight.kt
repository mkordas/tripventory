package io.tripventory.aviation.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class FlightTimePrecision { EXACT_INSTANT, DATE_ONLY, MONTH, YEAR }

/**
 * A historical flight known only by calendar dates (`RV-02`, TV-250). It carries no clock time, zone or instant, so nothing
 * is fabricated and it occupies no timeline window. The flight number and carrier are optional.
 */
data class DateOnlyFlight(
    val id: UUID,
    val userId: UUID,
    val candidateId: String,
    val flightNumber: String?,
    val carrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val departureDate: LocalDate,
    val arrivalDate: LocalDate,
    val createdAt: Instant,
    val timePrecision: FlightTimePrecision = FlightTimePrecision.DATE_ONLY
) {
    init {
        require(!arrivalDate.isBefore(departureDate)) { "Arrival date cannot be before the departure date" }
        require(originIata != destinationIata)
        require(timePrecision in setOf(FlightTimePrecision.DATE_ONLY, FlightTimePrecision.MONTH, FlightTimePrecision.YEAR)) {
            "Coarse flight precision must be DATE_ONLY, MONTH or YEAR"
        }
    }
}
