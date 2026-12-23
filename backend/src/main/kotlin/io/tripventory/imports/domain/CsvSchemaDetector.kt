package io.tripventory.imports.domain

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** The import layouts the flight importer understands (`TV-252`, `TV-253`). */
enum class CsvSchema { NATIVE, MYFLIGHTRADAR24, OPENFLIGHTS, FLIGHTY, APP_IN_THE_AIR, ICS }

/** One problem found while reading a source row, reported on the staged row as an issue. */
data class CsvFieldProblem(val code: String, val message: String)

/**
 * A source row in the importer's neutral shape. Times are optional: a row without clock times stays `DATE_ONLY`
 * (`RV-02`) and no time is ever invented. [duration] and [arrivalDate] disambiguate which calendar day the arrival falls on.
 */
data class CsvFlightFields(
    val flightNumber: String?,
    val originIata: String?,
    val destinationIata: String?,
    val departureDate: LocalDate?,
    val departureTime: LocalTime?,
    val arrivalTime: LocalTime?,
    val duration: Duration?,
    val problems: List<CsvFieldProblem> = emptyList(),
    val arrivalDate: LocalDate? = null,
    /** Explicit precision for coarse unambiguous dates (`MONTH` for `YYYY-MM`, `YEAR` for `YYYY`); null for exact day/timed rows. */
    val coarsePrecision: String? = null,
    val departureSpanStart: LocalDate? = null,
    val departureSpanEnd: LocalDate? = null,
)

/** Turns one record of a third-party export into [CsvFlightFields]; [columns] maps normalised header -> value. */
interface CsvSourceAdapter {
    val schema: CsvSchema
    fun adapt(columns: (String) -> String): CsvFlightFields
}

object CsvSchemaDetector {
    val nativeHeaders = listOf(
        "flight_number", "origin_iata", "destination_iata",
        "scheduled_departure_local", "scheduled_departure_zone", "scheduled_departure_offset",
        "scheduled_arrival_local", "scheduled_arrival_zone", "scheduled_arrival_offset"
    )
    private val fr24Headers = listOf("date", "flight number", "from", "to", "dep time", "arr time")
    private val openFlightsHeaders = listOf("date", "from", "to", "flight_number")
    private val flightyHeaders = listOf("date", "airline", "flight", "from", "to", "gate departure (scheduled)", "gate arrival (scheduled)")
    private val aitaCombinedHeaders = listOf("airline", "flight", "from", "to", "departure", "arrival")
    private val aitaSplitFromToHeaders = listOf("from", "to", "departure date")
    private val aitaSplitOriginDestHeaders = listOf("origin", "destination", "departure date")

    /** Header cells are matched case-insensitively and ignore a leading byte-order mark. */
    fun normalise(headers: List<String>): List<String> =
        headers.mapIndexed { index, value -> (if (index == 0) value.removePrefix("\uFEFF") else value).trim().lowercase() }

    /** The recognised schema, or `null` when the header row matches none of them. */
    fun detect(headers: List<String>): CsvSchema? {
        val set = normalise(headers).toSet()
        return when {
            set.containsAll(nativeHeaders) -> CsvSchema.NATIVE
            set.containsAll(flightyHeaders) -> CsvSchema.FLIGHTY
            set.containsAll(fr24Headers) -> CsvSchema.MYFLIGHTRADAR24
            set.containsAll(openFlightsHeaders) -> CsvSchema.OPENFLIGHTS
            set.containsAll(aitaCombinedHeaders) || set.containsAll(aitaSplitFromToHeaders) || set.containsAll(aitaSplitOriginDestHeaders) ->
                CsvSchema.APP_IN_THE_AIR
            else -> null
        }
    }

    fun adapterFor(schema: CsvSchema): CsvSourceAdapter? = when (schema) {
        CsvSchema.NATIVE, CsvSchema.ICS -> null
        CsvSchema.MYFLIGHTRADAR24 -> Fr24CsvAdapter
        CsvSchema.OPENFLIGHTS -> OpenFlightsCsvAdapter
        CsvSchema.FLIGHTY -> FlightyCsvAdapter
        CsvSchema.APP_IN_THE_AIR -> AppInTheAirCsvAdapter
    }
}

/** Shared value parsing for the adapters. Every parser returns `null` for a blank cell. */
internal object CsvFieldParsers {
    private val flightNumberPattern = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    private val digitsOnlyPattern = Regex("\\d{1,4}[A-Z]?")
    private val carrierPattern = Regex("[A-Z0-9]{2,3}")
    private val durationPattern = Regex("(\\d+):(\\d{2})(?::(\\d{2}))?")
    private val isoMonthPattern = Regex("(\\d{4})-(0[1-9]|1[0-2])")
    private val isoYearPattern = Regex("(\\d{4})")

    data class ParsedDateOrSpan(
        val date: LocalDate? = null,
        val coarsePrecision: String? = null,
        val spanStart: LocalDate? = null,
        val spanEnd: LocalDate? = null,
    )

    /**
     * Parses an exact ISO date (`YYYY-MM-DD`), an unambiguous month (`YYYY-MM`), or an unambiguous year (`YYYY`).
     * Ambiguous inputs (e.g. `03/2024`, `2024-3`, month names) are rejected as `INVALID_DATE` and never coerced to Jan 1.
     */
    fun coarseOrExactDate(raw: String, problems: MutableList<CsvFieldProblem>): ParsedDateOrSpan {
        val trimmed = raw.trim()
        isoMonthPattern.matchEntire(trimmed)?.let { m ->
            val year = m.groupValues[1].toInt()
            val month = m.groupValues[2].toInt()
            if (year in 1900..2200) {
                val start = LocalDate.of(year, month, 1)
                return ParsedDateOrSpan(coarsePrecision = "MONTH", spanStart = start, spanEnd = start.withDayOfMonth(start.lengthOfMonth()))
            }
        }
        isoYearPattern.matchEntire(trimmed)?.let { m ->
            val year = m.groupValues[1].toInt()
            if (year in 1900..2200) {
                return ParsedDateOrSpan(coarsePrecision = "YEAR", spanStart = LocalDate.of(year, 1, 1), spanEnd = LocalDate.of(year, 12, 31))
            }
        }
        val exact = date(raw, problems)
        return ParsedDateOrSpan(date = exact)
    }

    fun flightNumber(raw: String, problems: MutableList<CsvFieldProblem>): String? {
        val value = raw.filterNot(Char::isWhitespace).uppercase().takeIf(String::isNotEmpty) ?: return null
        if (!flightNumberPattern.matches(value)) {
            problems += CsvFieldProblem("INVALID_FLIGHT_NUMBER", "Flight number must look like LO123 (airline code and up to four digits), or be left empty")
            return null
        }
        return value
    }

    /** Combines separate Airline + Flight columns (Flighty / App in the Air) when Flight is numeric only. */
    fun combinedFlightNumber(airlineRaw: String, flightRaw: String, problems: MutableList<CsvFieldProblem>): String? {
        val flight = flightRaw.filterNot(Char::isWhitespace).uppercase()
        if (flight.isEmpty()) return null
        if (digitsOnlyPattern.matches(flight)) {
            val carrier = airlineRaw.filterNot(Char::isWhitespace).uppercase()
            if (carrier.isEmpty()) return null
            if (!carrierPattern.matches(carrier)) {
                problems += CsvFieldProblem("INVALID_FLIGHT_NUMBER", "Airline code must be two or three letters/digits when paired with a numeric flight")
                return null
            }
            return flightNumber("$carrier$flight", problems)
        }
        return flightNumber(flight, problems)
    }

    fun date(raw: String, problems: MutableList<CsvFieldProblem>): LocalDate? {
        val value = raw.trim().take(10)
        return runCatching { LocalDate.parse(value) }.getOrNull()
            ?: run { problems += CsvFieldProblem("INVALID_DATE", "Date must use the format YYYY-MM-DD"); null }
    }

    /** `HH:mm` or `HH:mm:ss`; blank means the clock time is unknown. */
    fun time(raw: String, code: String, problems: MutableList<CsvFieldProblem>): LocalTime? {
        val value = raw.trim().takeIf(String::isNotEmpty) ?: return null
        return runCatching { LocalTime.parse(value) }.getOrNull()
            ?: run { problems += CsvFieldProblem(code, "Time must use the format HH:mm"); null }
    }

    /**
     * Parses `YYYY-MM-DDTHH:mm[:ss][offset]`, `YYYY-MM-DD HH:mm[:ss]`, `YYYY-MM-DD`, or `HH:mm[:ss]`.
     * Never invents a clock time when only a date is present.
     */
    fun dateTimeOrDate(raw: String, timeCode: String, problems: MutableList<CsvFieldProblem>): Pair<LocalDate?, LocalTime?> {
        val value = raw.trim()
        if (value.isEmpty()) return null to null
        if (value.length == 10 && value[4] == '-' && value[7] == '-') {
            val d = runCatching { LocalDate.parse(value) }.getOrNull()
            if (d != null) return d to null
        }
        val normalized = value.replace(' ', 'T')
        runCatching { java.time.OffsetDateTime.parse(normalized) }.getOrNull()?.let { return it.toLocalDate() to it.toLocalTime() }
        runCatching { java.time.LocalDateTime.parse(normalized) }.getOrNull()?.let { return it.toLocalDate() to it.toLocalTime() }
        runCatching { LocalTime.parse(value) }.getOrNull()?.let { return null to it }
        problems += CsvFieldProblem(timeCode, "Timestamp must use YYYY-MM-DD HH:mm or HH:mm")
        return null to null
    }

    fun isCanceled(raw: String): Boolean = raw.trim().lowercase() in setOf("true", "yes", "1", "canceled", "cancelled")

    /** `HH:MM[:SS]`; a zero or unreadable duration is treated as unknown rather than as a problem. */
    fun duration(raw: String): Duration? {
        val match = durationPattern.matchEntire(raw.trim()) ?: return null
        val hours = match.groupValues[1].toLongOrNull() ?: return null
        val minutes = match.groupValues[2].toLongOrNull() ?: return null
        val seconds = match.groupValues[3].ifEmpty { "0" }.toLongOrNull() ?: return null
        if (minutes > 59 || seconds > 59) return null
        val total = runCatching { Duration.ofHours(hours).plusMinutes(minutes).plusSeconds(seconds) }.getOrNull() ?: return null
        return total.takeIf { !it.isZero && !it.isNegative }
    }
}
