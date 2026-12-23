package io.tripventory.aviation.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

enum class FlightTimePrecision {
    EXACT_INSTANT, DATE_ONLY, MONTH, YEAR;

    val isHistoricalCoarse: Boolean get() = this == MONTH || this == YEAR
    val isUntimed: Boolean get() = this != EXACT_INSTANT
}

/**
 * A historical untimed flight (`DATE_ONLY`, `MONTH` or `YEAR`; `RV-02`, TV-250, TV-1141).
 * It carries no clock time, zone or instant, so nothing is fabricated and it occupies no timeline window.
 * For `MONTH` and `YEAR`, [departureDate]/[arrivalDate] are null and [departureSpanStart]/[departureSpanEnd]
 * carry the closed inclusive month or year span. The flight number and carrier are optional.
 */
data class DateOnlyFlight(
    val id: UUID,
    val userId: UUID,
    val candidateId: String,
    val flightNumber: String?,
    val carrierCode: String?,
    val originIata: String,
    val destinationIata: String,
    val departureDate: LocalDate?,
    val arrivalDate: LocalDate?,
    val createdAt: Instant,
    val timePrecision: FlightTimePrecision = FlightTimePrecision.DATE_ONLY,
    val departureSpanStart: LocalDate? = null,
    val departureSpanEnd: LocalDate? = null,
    val status: FlightStatus = FlightStatus.COMPLETED,
    val actualDestinationIata: String? = null,
    val rowVersion: Long = 0,
) {
    init {
        require(timePrecision.isUntimed) { "Historical untimed flight cannot use EXACT_INSTANT precision" }
        require(status == FlightStatus.COMPLETED || status == FlightStatus.DIVERTED) {
            "Historical untimed flights must be COMPLETED or DIVERTED"
        }
        require(originIata != destinationIata)
        if (timePrecision == FlightTimePrecision.DATE_ONLY) {
            require(departureDate != null && arrivalDate != null) { "DATE_ONLY flight requires departureDate and arrivalDate" }
            require(!arrivalDate.isBefore(departureDate)) { "Arrival date cannot be before the departure date" }
            require(departureSpanStart == null && departureSpanEnd == null) { "DATE_ONLY flight must not carry a coarse span" }
        } else {
            require(departureDate == null && arrivalDate == null) { "${timePrecision.name} flight must not carry exact dates" }
            require(departureSpanStart != null && departureSpanEnd != null) { "${timePrecision.name} flight requires departureSpanStart and departureSpanEnd" }
            require(!departureSpanEnd.isBefore(departureSpanStart)) { "Departure span end cannot be before start" }
        }
    }
}
