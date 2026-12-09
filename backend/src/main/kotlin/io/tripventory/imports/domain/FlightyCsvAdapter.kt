package io.tripventory.imports.domain

/**
 * Flighty CSV export (`TV-253`):
 * `Date,Airline,Flight,From,To,...,Canceled,...,Gate Departure (Scheduled),...,Gate Arrival (Scheduled),...`.
 * Timestamps are airport-local without an offset; rows without clock times stay `DATE_ONLY` (`RV-02`).
 * Rows marked `Canceled` are flagged `CANCELED_FLIGHT` so canceled flights are never imported as flown.
 */
object FlightyCsvAdapter : CsvSourceAdapter {
    override val schema = CsvSchema.FLIGHTY

    private val depColumns = listOf(
        "gate departure (scheduled)",
        "gate departure (actual)",
        "take off (scheduled)",
        "take off (actual)"
    )
    private val arrColumns = listOf(
        "gate arrival (scheduled)",
        "gate arrival (actual)",
        "landing (scheduled)",
        "landing (actual)"
    )

    override fun adapt(columns: (String) -> String): CsvFlightFields {
        val problems = mutableListOf<CsvFieldProblem>()
        if (CsvFieldParsers.isCanceled(columns("canceled"))) {
            problems += CsvFieldProblem("CANCELED_FLIGHT", "Flight is marked as canceled in the Flighty export")
        }
        val depRaw = depColumns.firstNotNullOfOrNull { columns(it).trim().takeIf(String::isNotEmpty) }.orEmpty()
        val arrRaw = arrColumns.firstNotNullOfOrNull { columns(it).trim().takeIf(String::isNotEmpty) }.orEmpty()
        val (depDateFromStamp, depTime) = CsvFieldParsers.dateTimeOrDate(depRaw, "INVALID_DEPARTURE_TIME", problems)
        val (arrDateFromStamp, arrTime) = CsvFieldParsers.dateTimeOrDate(arrRaw, "INVALID_ARRIVAL_TIME", problems)
        val dateRaw = columns("date").trim()
        val departureDate = if (dateRaw.isNotEmpty()) {
            CsvFieldParsers.date(dateRaw, problems)
        } else {
            depDateFromStamp ?: run {
                problems += CsvFieldProblem("INVALID_DATE", "Date must use the format YYYY-MM-DD")
                null
            }
        }
        return CsvFlightFields(
            flightNumber = CsvFieldParsers.combinedFlightNumber(columns("airline"), columns("flight"), problems),
            originIata = Fr24CsvAdapter.iata(columns("from"), "Origin", "INVALID_ORIGIN", problems),
            destinationIata = Fr24CsvAdapter.iata(columns("to"), "Destination", "INVALID_DESTINATION", problems),
            departureDate = departureDate,
            departureTime = depTime,
            arrivalTime = arrTime,
            duration = null,
            problems = problems,
            arrivalDate = arrDateFromStamp
        )
    }
}
