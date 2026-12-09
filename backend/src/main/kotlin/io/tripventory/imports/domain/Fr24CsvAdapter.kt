package io.tripventory.imports.domain

/**
 * myFlightradar24 export: `Date,Flight number,From,To,Dep time,Arr time,Duration,...`. `From`/`To` read like
 * `Warsaw / Chopin (WAW/EPWA)`; times are local to the airport and carry no zone or arrival date.
 */
object Fr24CsvAdapter : CsvSourceAdapter {
    override val schema = CsvSchema.MYFLIGHTRADAR24
    private val codes = Regex("\\(([A-Za-z0-9]{3})(?:/[A-Za-z0-9]{3,4})?\\)\\s*$")

    internal fun iata(raw: String, label: String, code: String, problems: MutableList<CsvFieldProblem>): String? {
        val value = raw.trim()
        val found = codes.find(value)?.groupValues?.get(1) ?: value.takeIf { Regex("[A-Za-z0-9]{3}").matches(it) }
        return found?.uppercase() ?: run {
            problems += CsvFieldProblem(code, "$label must end with a three-character IATA code, for example \"Warsaw / Chopin (WAW/EPWA)\"")
            null
        }
    }

    override fun adapt(columns: (String) -> String): CsvFlightFields {
        val problems = mutableListOf<CsvFieldProblem>()
        return CsvFlightFields(
            flightNumber = CsvFieldParsers.flightNumber(columns("flight number"), problems),
            originIata = iata(columns("from"), "Origin", "INVALID_ORIGIN", problems),
            destinationIata = iata(columns("to"), "Destination", "INVALID_DESTINATION", problems),
            departureDate = CsvFieldParsers.date(columns("date"), problems),
            departureTime = CsvFieldParsers.time(columns("dep time"), "INVALID_DEPARTURE_TIME", problems),
            arrivalTime = CsvFieldParsers.time(columns("arr time"), "INVALID_ARRIVAL_TIME", problems),
            duration = CsvFieldParsers.duration(columns("duration")),
            problems = problems
        )
    }
}
