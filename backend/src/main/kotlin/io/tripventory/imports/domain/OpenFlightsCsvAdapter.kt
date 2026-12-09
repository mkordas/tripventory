package io.tripventory.imports.domain

/**
 * OpenFlights flight-log export: `Date,From,To,Flight_Number,Airline,Distance,Duration,...`. It has a date and plain IATA
 * codes but no clock times, so every row stays `DATE_ONLY`; the flight number is optional.
 */
object OpenFlightsCsvAdapter : CsvSourceAdapter {
    override val schema = CsvSchema.OPENFLIGHTS

    override fun adapt(columns: (String) -> String): CsvFlightFields {
        val problems = mutableListOf<CsvFieldProblem>()
        return CsvFlightFields(
            flightNumber = CsvFieldParsers.flightNumber(columns("flight_number"), problems),
            originIata = Fr24CsvAdapter.iata(columns("from"), "Origin", "INVALID_ORIGIN", problems),
            destinationIata = Fr24CsvAdapter.iata(columns("to"), "Destination", "INVALID_DESTINATION", problems),
            departureDate = CsvFieldParsers.date(columns("date"), problems),
            departureTime = null,
            arrivalTime = null,
            duration = null,
            problems = problems
        )
    }
}
