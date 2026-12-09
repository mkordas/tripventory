package io.tripventory.imports.domain

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

/** The CSV layouts the flight importer understands (`TV-252`). */
enum class CsvSchema { NATIVE, MYFLIGHTRADAR24, OPENFLIGHTS }

/** One problem found while reading a source row, reported on the staged row as an issue. */
data class CsvFieldProblem(val code: String, val message: String)

/**
 * A source row in the importer's neutral shape. Times are optional: a row without clock times stays `DATE_ONLY`
 * (`RV-02`) and no time is ever invented. [duration] only disambiguates which calendar day the arrival falls on.
 */
data class CsvFlightFields(
    val flightNumber: String?,
    val originIata: String?,
    val destinationIata: String?,
    val departureDate: LocalDate?,
    val departureTime: LocalTime?,
    val arrivalTime: LocalTime?,
    val duration: Duration?,
    val problems: List<CsvFieldProblem> = emptyList()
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

    /** Header cells are matched case-insensitively and ignore a leading byte-order mark. */
    fun normalise(headers: List<String>): List<String> =
        headers.mapIndexed { index, value -> (if (index == 0) value.removePrefix("\uFEFF") else value).trim().lowercase() }

    /** The recognised schema, or `null` when the header row matches none of them. */
    fun detect(headers: List<String>): CsvSchema? {
        val set = normalise(headers).toSet()
        return when {
            set.containsAll(nativeHeaders) -> CsvSchema.NATIVE
            set.containsAll(fr24Headers) -> CsvSchema.MYFLIGHTRADAR24
            set.containsAll(openFlightsHeaders) -> CsvSchema.OPENFLIGHTS
            else -> null
        }
    }

    fun adapterFor(schema: CsvSchema): CsvSourceAdapter? = when (schema) {
        CsvSchema.NATIVE -> null
        CsvSchema.MYFLIGHTRADAR24 -> Fr24CsvAdapter
        CsvSchema.OPENFLIGHTS -> OpenFlightsCsvAdapter
    }
}

/** Shared value parsing for the adapters. Every parser returns `null` for a blank cell. */
internal object CsvFieldParsers {
    private val flightNumberPattern = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    private val durationPattern = Regex("(\\d+):(\\d{2})(?::(\\d{2}))?")

    fun flightNumber(raw: String, problems: MutableList<CsvFieldProblem>): String? {
        val value = raw.filterNot(Char::isWhitespace).uppercase().takeIf(String::isNotEmpty) ?: return null
        if (!flightNumberPattern.matches(value)) {
            problems += CsvFieldProblem("INVALID_FLIGHT_NUMBER", "Flight number must look like LO123 (airline code and up to four digits), or be left empty")
            return null
        }
        return value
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
