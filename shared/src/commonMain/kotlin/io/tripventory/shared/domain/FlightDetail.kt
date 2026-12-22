package io.tripventory.shared.domain

enum class FlightDetailField { DEPARTURE, ARRIVAL, AIRCRAFT, DESTINATION }

/** A local wall-clock time with its IANA zone. The UTC instant stays authoritative on the server. */
data class FlightDetailMoment(val localDateTime: String, val zoneId: String, val utcOffset: String? = null)

/**
 * One scheduled-versus-actual comparison. Only fields that apply carry values: time rows use the
 * moments, aircraft and destination rows use the text values. [source] is present only when an
 * actual value exists (PROVIDER, CSV_IMPORT or MANUAL_USER).
 */
data class FlightDetailRow(
    val field: FlightDetailField,
    val scheduledMoment: FlightDetailMoment? = null,
    val actualMoment: FlightDetailMoment? = null,
    val scheduledText: String? = null,
    val actualText: String? = null,
    val source: String? = null,
    /** False for cancelled flights: no actual values exist, so the actual column is not shown. */
    val showActual: Boolean = true
) {
    val hasActual: Boolean get() = actualMoment != null || actualText != null
}

/** Builds the detail rows without inventing values: a missing actual stays missing. */
fun flightDetailRows(flight: SavedFlightOption): List<FlightDetailRow> {
    fun moment(local: String?, zone: String?, offset: String?) =
        if (local.isNullOrBlank() || zone.isNullOrBlank()) null else FlightDetailMoment(local, zone, offset)

    val actualDeparture = moment(flight.actualDepartureLocal, flight.actualDepartureZone ?: flight.departureZone, flight.actualDepartureOffset)
    val actualArrival = moment(flight.actualArrivalLocal, flight.actualArrivalZone ?: flight.arrivalZone, flight.actualArrivalOffset)
    val actualAircraft = flight.actualAircraftRegistration?.takeIf(String::isNotBlank)
    val actualDestination = flight.actualDestinationIata?.takeIf(String::isNotBlank)

    val cancelled = flight.status == "CANCELLED"
    val rows = listOf(
        FlightDetailRow(
            FlightDetailField.DEPARTURE,
            scheduledMoment = moment(flight.scheduledDepartureLocal, flight.departureZone, flight.scheduledDepartureOffset),
            actualMoment = actualDeparture,
            source = flight.departureSource.takeIf { actualDeparture != null }
        ),
        FlightDetailRow(
            FlightDetailField.ARRIVAL,
            scheduledMoment = moment(flight.scheduledArrivalLocal, flight.arrivalZone, flight.scheduledArrivalOffset),
            actualMoment = actualArrival,
            source = flight.arrivalSource.takeIf { actualArrival != null }
        ),
        FlightDetailRow(
            FlightDetailField.AIRCRAFT,
            scheduledText = flight.aircraftTypeCode?.takeIf(String::isNotBlank),
            actualText = actualAircraft,
            source = flight.aircraftSource.takeIf { actualAircraft != null }
        ),
        FlightDetailRow(
            FlightDetailField.DESTINATION,
            scheduledText = flight.scheduledDestinationIata?.takeIf(String::isNotBlank),
            actualText = actualDestination,
            source = flight.destinationSource.takeIf { actualDestination != null }
        )
    )
    // The destination only differs from the schedule after a diversion; otherwise the row would read as missing data.
    return rows
        .filter { it.field != FlightDetailField.DESTINATION || it.hasActual || flight.status == "DIVERTED" }
        .map { if (cancelled) it.copy(showActual = false) else it }
}
