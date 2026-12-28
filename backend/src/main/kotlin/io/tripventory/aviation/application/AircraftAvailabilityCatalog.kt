package io.tripventory.aviation.application

import java.time.LocalDate

/** One reviewed availability and collection-scope row from `catalogue/aircraft-availability.tsv`. */
data class AircraftAvailabilityEntry(
    val icao: String,
    val availability: String,
    val collectionScope: String,
    val source: String,
    val effectiveDate: String,
)

/**
 * Strict parser for `catalogue/aircraft-availability.tsv`.
 * Keeps commercial availability independent from production status and rarity.
 */
object AircraftAvailabilityCatalog {
    private const val FILE = "aircraft-availability.tsv"
    private val header = listOf("icao", "availability", "collection_scope", "source", "effective_date")
    private val availabilities = setOf(
        "SCHEDULED_PASSENGER",
        "LIMITED_PASSENGER",
        "CHARTER",
        "SPECIAL_EXPERIENCE",
        "HISTORICAL",
        "NON_PASSENGER",
        "UNKNOWN",
    )
    private val scopes = setOf(
        "ESSENTIALS",
        "COMMERCIAL",
        "EXTENDED",
        "LEGACY",
        "NON_PASSENGER",
    )

    fun parse(text: String, knownTypes: Set<String>): Map<String, AircraftAvailabilityEntry> {
        val lines = text.lineSequence().mapIndexed { i, line -> (i + 1) to line.trimEnd('\r') }
            .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList()
        require(lines.isNotEmpty()) { "$FILE is empty" }
        require(lines.first().second.split('\t') == header) { "Unexpected $FILE header" }
        return buildMap {
            for ((n, line) in lines.drop(1)) {
                val r = line.split('\t').map { it.trim() }
                require(r.size == header.size) { "$FILE row $n: expected ${header.size} columns" }
                val icao = r[0].uppercase()
                require(icao in knownTypes) { "$FILE row $n: unknown ICAO designator $icao" }
                require(r[1] in availabilities) { "$FILE row $n: invalid availability ${r[1]}" }
                require(r[2] in scopes) { "$FILE row $n: invalid collection_scope ${r[2]}" }
                require(r[3].isNotEmpty()) { "$FILE row $n: missing source" }
                runCatching { LocalDate.parse(r[4]) }
                    .getOrElse { throw IllegalArgumentException("$FILE row $n: invalid effective_date ${r[4]}") }
                require(put(icao, AircraftAvailabilityEntry(icao, r[1], r[2], r[3], r[4])) == null) {
                    "$FILE row $n: duplicate $icao"
                }
            }
            require(keys == knownTypes) { "$FILE missing entries for: ${knownTypes - keys}" }
        }
    }
}
