package io.tripventory.geography.application

import io.tripventory.geography.domain.Airport
import java.time.LocalDate
import java.util.UUID

/** One manifest row: [iata] belonged to the airport identified by [ident] / [name] between [validFrom] and [validTo] (inclusive, null = open). */
data class HistoricalIataCode(
    val iata: String,
    val ident: String?,
    val name: String,
    val lifecycle: String,
    val validFrom: LocalDate?,
    val validTo: LocalDate?,
    val source: String
) {
    fun covers(date: LocalDate) = (validFrom == null || !date.isBefore(validFrom)) && (validTo == null || !date.isAfter(validTo))
}

object HistoricalIataCodeCatalog {
    private const val FILE = "airport-historical-codes.tsv"
    private val LIFECYCLES = setOf("ACTIVE", "CLOSED", "ANY")

    fun parse(text: String): List<HistoricalIataCode> {
        val seen = mutableSetOf<Triple<String, String, LocalDate?>>()
        return tsvRows(FILE, text, listOf("iata", "ident", "name", "lifecycle", "valid_from", "valid_to", "source")).map { (no, r) ->
            val iata = r[0].uppercase()
            require(Regex("[A-Z0-9]{3}").matches(iata)) { "$FILE row $no: bad IATA code" }
            val ident = r[1].takeIf { it != "-" }?.uppercase()
            require(ident == null || historicAirportIdent.matches(ident)) { "$FILE row $no: bad ident" }
            require(r[3] in LIFECYCLES) { "$FILE row $no: lifecycle must be one of $LIFECYCLES" }
            fun date(value: String, column: String) = if (value == "-") null else runCatching { LocalDate.parse(value) }.getOrNull()
                ?: throw IllegalArgumentException("$FILE row $no: $column must be an ISO date or -")
            val from = date(r[4], "valid_from")
            val to = date(r[5], "valid_to")
            require(from == null || to == null || !from.isAfter(to)) { "$FILE row $no: valid_from is after valid_to" }
            require(seen.add(Triple(iata, ident ?: r[2].lowercase(), from))) { "$FILE row $no: duplicate lineage row for $iata" }
            HistoricalIataCode(iata, ident, r[2], r[3], from, to, r[6])
        }.also { rows ->
            rows.groupBy { it.iata }.forEach { (iata, holdings) ->
                holdings.sortedBy { it.validFrom ?: LocalDate.MIN }.zipWithNext().forEach { (old, next) ->
                    require((old.validTo ?: LocalDate.MAX).isBefore(next.validFrom ?: LocalDate.MIN)) {
                        "$FILE: overlapping IATA holdings for $iata (${old.name} and ${next.name})"
                    }
                }
            }
        }
    }
}

/** A dated lineage row attached to the airport that held the code. [icao] is the identifier used to load the full airport. */
data class IataHolding(val airportId: UUID, val iata: String, val icao: String?, val name: String, val validFrom: LocalDate?, val validTo: LocalDate?, val source: String) {
    fun covers(date: LocalDate) = (validFrom == null || !date.isBefore(validFrom)) && (validTo == null || !date.isAfter(validTo))
}

/** A confirmed closure: only airports with both a closure date and a cited source can reject later flights (TV-098). */
data class ConfirmedClosure(val closedOn: LocalDate, val source: String)

interface AirportCodeLineage {
    /** Every dated holding of [iata], oldest first; empty when the code has no recorded lineage. */
    fun holdings(iata: String): List<IataHolding>
    fun closure(airportId: UUID): ConfirmedClosure?
    /** The airport's IATA code on [date]: its lineage row when one covers the date, else its current code. */
    fun iataOn(airportId: UUID, date: LocalDate): String?
}

/** An airport resolved for a flight date together with the IATA code it carried then (which may differ from today's). */
data class ResolvedAirport(val airport: Airport, val iata: String)

/**
 * Resolves what the user typed plus the flight's local date to one airport (TV-223).
 * - A three-letter code with recorded lineage (HKG, IST, DEN...) selects the airport that held it that day. A cutover day with two holders is ambiguous:
 *   the user must type the ICAO code. A date no holder covers is rejected rather than guessed.
 * - A code without lineage keeps the current-catalogue lookup; an ICAO / OurAirports ident selects that airport directly.
 * - An airport with a confirmed closure date and source rejects flights dated after it, citing the source. A closed airport without both is not blocked.
 */
@org.springframework.stereotype.Service
class HistoricalAirportResolver(private val airports: AirportCatalogService, private val lineage: AirportCodeLineage) {
    fun resolve(input: String, flightDate: LocalDate, label: String): ResolvedAirport {
        val code = input.trim().uppercase()
        val airport = if (code.length == 3) byIata(code, flightDate, label) else airports.requireByIdentifier(code)
        lineage.closure(airport.geoEntityId)?.let { closure ->
            require(!flightDate.isAfter(closure.closedOn)) {
                "$label airport ${airport.name} closed on ${closure.closedOn} (source: ${closure.source}), so it cannot be used for a flight on $flightDate"
            }
        }
        if (code.length == 3) return ResolvedAirport(airport, code)
        val iata = lineage.iataOn(airport.geoEntityId, flightDate)?.takeIf { it.length == 3 }
            ?: throw IllegalArgumentException("$label airport ${airport.name} had no IATA code on $flightDate, so it cannot be used for a flight yet")
        return ResolvedAirport(airport, iata)
    }

    /** A coarse date must not resolve a reused IATA code by pretending the first day is known. */
    fun resolveCoarse(input: String, start: LocalDate, end: LocalDate, label: String): ResolvedAirport {
        require(!end.isBefore(start)) { "Invalid flight date span" }
        val code = input.trim().uppercase()
        if (code.length == 3) {
            val possible = lineage.holdings(code).filter {
                (it.validFrom == null || !it.validFrom.isAfter(end)) &&
                    (it.validTo == null || !it.validTo.isBefore(start))
            }.distinctBy { it.airportId }
            require(possible.size <= 1) {
                "$label code $code can refer to multiple airports during $start to $end: " +
                    possible.joinToString { "${it.name} (${it.icao ?: "no ICAO code"})" } +
                    ". Choose the airport's ICAO code or a more precise date."
            }
        }
        // Keep the existing closure and code validation. Explicit identifiers are
        // physical airport choices, not an inference that a reused IATA was theirs.
        return resolve(input, start, label)
    }

    private fun byIata(code: String, date: LocalDate, label: String): Airport {
        val holdings = lineage.holdings(code)
        if (holdings.isEmpty()) return airports.requireByIataCode(code)
        val holders = holdings.filter { it.covers(date) }
        // Only the current holder is recorded (its predecessor is not in the imported catalogue) and the flight predates it: keep the plain
        // catalogue lookup rather than reject a flight that was accepted before lineage existed.
        if (holders.isEmpty() && holdings.all { it.validFrom != null && date.isBefore(it.validFrom) }) return airports.requireByIataCode(code)
        require(holders.isNotEmpty()) {
            "$label code $code was not assigned to a known airport on $date (known: ${holdings.joinToString("; ") { it.describe() }})"
        }
        require(holders.size == 1) {
            "$label code $code was shared on $date by ${holders.joinToString(" and ") { "${it.name} (${it.icao ?: "no ICAO code"})" }}. Enter the ICAO code of the airport you used."
        }
        val holder = holders.single()
        val icao = holder.icao ?: throw IllegalArgumentException("$label airport ${holder.name} has no ICAO code in the catalogue yet, so $code cannot be resolved for $date")
        val airport = airports.requireByIdentifier(icao)
        require(airport.geoEntityId == holder.airportId) { "$label airport $icao is ambiguous in the catalogue; the lineage for $code needs review" }
        return airport
    }

    private fun IataHolding.describe() = "$name ${validFrom ?: "…"} to ${validTo ?: "today"} (source: $source)"
}
