package io.tripventory.imports.domain

/**
 * App in the Air CSV export (`TV-253`). Supports both common export layouts:
 * - Combined timestamps: `Airline,Flight,From,To,Departure,Arrival,...`
 * - Split date/time columns: `From/Origin,To/Destination,Departure Date,Departure Time,Arrival Date,Arrival Time,Airline,Flight/Flight Number`
 * Missing clock times stay `DATE_ONLY` (`RV-02`) and are never fabricated.
 */
object AppInTheAirCsvAdapter : CsvSourceAdapter {
    override val schema = CsvSchema.APP_IN_THE_AIR

    override fun adapt(columns: (String) -> String): CsvFlightFields {
        val problems = mutableListOf<CsvFieldProblem>()
        val fromRaw = columns("from").ifBlank { columns("origin") }
        val toRaw = columns("to").ifBlank { columns("destination") }
        val flightRaw = columns("flight").ifBlank { columns("flight number") }

        val depCombined = columns("departure").trim()
        val arrCombined = columns("arrival").trim()
        val (depDate, depTime) = if (depCombined.isNotEmpty()) {
            val parsed = CsvFieldParsers.dateTimeOrDate(depCombined, "INVALID_DEPARTURE_TIME", problems)
            val date = parsed.first ?: columns("date").trim().takeIf(String::isNotEmpty)?.let { CsvFieldParsers.date(it, problems) }
            date to parsed.second
        } else {
            val date = CsvFieldParsers.date(columns("departure date").ifBlank { columns("date") }, problems)
            val time = CsvFieldParsers.time(columns("departure time"), "INVALID_DEPARTURE_TIME", problems)
            date to time
        }

        val (arrDate, arrTime) = if (arrCombined.isNotEmpty()) {
            CsvFieldParsers.dateTimeOrDate(arrCombined, "INVALID_ARRIVAL_TIME", problems)
        } else {
            val arrDateRaw = columns("arrival date").trim()
            val date = if (arrDateRaw.isNotEmpty()) CsvFieldParsers.date(arrDateRaw, problems) else null
            val time = CsvFieldParsers.time(columns("arrival time"), "INVALID_ARRIVAL_TIME", problems)
            date to time
        }

        return CsvFlightFields(
            flightNumber = CsvFieldParsers.combinedFlightNumber(columns("airline"), flightRaw, problems),
            originIata = Fr24CsvAdapter.iata(fromRaw, "Origin", "INVALID_ORIGIN", problems),
            destinationIata = Fr24CsvAdapter.iata(toRaw, "Destination", "INVALID_DESTINATION", problems),
            departureDate = depDate,
            departureTime = depTime,
            arrivalTime = arrTime,
            duration = CsvFieldParsers.duration(columns("duration")),
            problems = problems,
            arrivalDate = arrDate
        )
    }
}
