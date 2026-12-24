package io.tripventory.achievements.application

import io.tripventory.geography.domain.Airport

/** A frozen, source-backed edition, never "everything currently in a possibly partial database". */
internal class AirportCollectorEditions(private val rows: List<Edition>) {
    data class Edition(val id: String, val kind: String, val codes: Set<String>, val source: String)

    val setIds = rows.filter { it.kind == "COUNTRY" }.mapTo(linkedSetOf()) { it.id } + METRO_SET

    fun resolve(airports: List<Airport>, flownIds: Set<String>): Map<String, Set<String>> {
        // Match a physical airport by both its ICAO and IATA designators; ambiguous matches fail closed.
        val known = airports.filter { it.geoEntityId.toString() in flownIds }
            .mapNotNull { airport ->
                val icao = airport.icaoCode ?: return@mapNotNull null
                val iata = airport.iataCode ?: return@mapNotNull null
                "$icao:$iata" to airport.geoEntityId.toString()
            }.groupBy({ it.first }, { it.second }).mapNotNull { (key, ids) ->
                ids.distinct().singleOrNull()?.let { key to it }
            }.toMap()
        fun members(edition: Edition) = edition.codes.mapNotNullTo(linkedSetOf()) { known[it] }
        return buildMap {
            rows.filter { it.kind == "COUNTRY" }.forEach { edition -> put(edition.id, members(edition)) }
            // One city per edition, with at least two distinct flown airports; no municipality-name guessing.
            put(METRO_SET, rows.filter { it.kind == "METRO" && members(it).size >= 2 }.mapTo(linkedSetOf()) { it.id })
        }
    }

    companion object {
        const val METRO_SET = "MULTI_AIRPORT_METROS"
        fun parse(text: String): AirportCollectorEditions {
            val lines = text.lineSequence().filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(lines.first() == "id\tkind\ticao_iata_pairs\tsource")
            val editions = lines.drop(1).map { line ->
                val fields = line.split('\t')
                require(fields.size == 4 && fields[1] in setOf("COUNTRY", "METRO") && fields[3].startsWith("https://"))
                val codes = fields[2].split(",")
                require(codes.size >= 2 && codes.toSet().size == codes.size && codes.all { it.matches(Regex("[A-Z0-9]{4}:[A-Z0-9]{3}")) })
                Edition(fields[0], fields[1], codes.toSet(), fields[3])
            }
            require(editions.map { it.id }.distinct().size == editions.size)
            require(editions.map { it.codes }.distinct().size == editions.size)
            return AirportCollectorEditions(editions)
        }
        fun load() = parse(checkNotNull(AirportCollectorEditions::class.java.classLoader
            .getResourceAsStream("catalogue/airport-collector-editions.tsv")).bufferedReader(Charsets.UTF_8).use { it.readText() })
    }
}
