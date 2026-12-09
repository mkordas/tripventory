package io.tripventory.countries.application

import java.nio.charset.StandardCharsets

/** The identifiers of one airport that a [ConstituentAirportRules] lookup may match on (all optional, compared case-insensitively). */
data class AirportIdentifiers(val iataCode: String?, val icaoCode: String?, val sourceIdent: String?)

/**
 * Pure parser and resolver for `catalogue/constituent-airport-rules.tsv`: which constituent `TERRITORIAL_UNIT` (by its
 * `territorial_unit_detail.map_key`) an airport of a split ISO country sits in. Highest precedence wins:
 * `ICAO` > `IATA` > longest `ICAO_PREFIX` > `DEFAULT`; an airport that matches nothing has no constituent.
 */
class ConstituentAirportRules private constructor(private val entries: List<Entry>) {
    private data class Entry(val iso: String, val type: String, val value: String, val mapKey: String)

    private class CountryRules(
        val default: String?,
        val icao: Map<String, String>,
        val iata: Map<String, String>,
        val icaoPrefixes: List<Pair<String, String>>
    )

    private val rules: Map<String, CountryRules> = entries.groupBy(Entry::iso).mapValues { (_, list) ->
        CountryRules(
            default = list.singleOrNull { it.type == "DEFAULT" }?.mapKey,
            icao = list.filter { it.type == "ICAO" }.associate { it.value to it.mapKey },
            iata = list.filter { it.type == "IATA" }.associate { it.value to it.mapKey },
            icaoPrefixes = list.filter { it.type == "ICAO_PREFIX" }.map { it.value to it.mapKey }.sortedByDescending { it.first.length }
        )
    }

    /** ISO 3166-1 alpha-2 codes that have at least one rule. */
    val isoCodes: Set<String> get() = rules.keys

    /** Every constituent map key the rules can return; the linker checks that each exists in the catalogue. */
    val constituentMapKeys: Set<String> = entries.mapTo(sortedSetOf()) { it.mapKey }

    fun constituentMapKey(iso2: String?, airport: AirportIdentifiers): String? {
        val country = rules[iso2?.trim()?.uppercase()] ?: return null
        val icaoCodes = listOfNotNull(airport.icaoCode, airport.sourceIdent).map { it.trim().uppercase() }.filter(String::isNotEmpty)
        icaoCodes.firstNotNullOfOrNull(country.icao::get)?.let { return it }
        airport.iataCode?.trim()?.uppercase()?.let(country.iata::get)?.let { return it }
        country.icaoPrefixes.firstOrNull { (prefix, _) -> icaoCodes.any { it.startsWith(prefix) } }?.let { return it.second }
        return country.default
    }

    companion object {
        const val RESOURCE = "catalogue/constituent-airport-rules.tsv"
        private val HEADER = listOf("iso_country", "match_type", "match_value", "constituent_map_key")
        private val TYPES = setOf("DEFAULT", "ICAO_PREFIX", "ICAO", "IATA")

        fun parse(text: String): ConstituentAirportRules {
            val lines = text.lineSequence().map { it.trimEnd('\r') }.filter { it.isNotBlank() && !it.startsWith("#") }.toList()
            require(lines.isNotEmpty() && lines.first().split('\t') == HEADER) {
                "constituent-airport-rules.tsv must start with the header ${HEADER.joinToString("\t")}"
            }
            val entries = lines.drop(1).mapIndexed { index, line ->
                val cells = line.split('\t').map(String::trim)
                require(cells.size == HEADER.size) { "constituent-airport-rules.tsv data row ${index + 1} must have ${HEADER.size} tab-separated columns" }
                val (iso, type, value, mapKey) = cells
                require(iso.matches(Regex("[A-Z]{2}"))) { "constituent-airport-rules.tsv row ${index + 1}: iso_country '$iso' is not an ISO alpha-2 code" }
                require(type in TYPES) { "constituent-airport-rules.tsv row ${index + 1}: unknown match_type '$type'" }
                require(if (type == "DEFAULT") value == "*" else value.matches(Regex("[A-Z0-9]{2,4}"))) {
                    "constituent-airport-rules.tsv row ${index + 1}: invalid match_value '$value' for $type"
                }
                require(mapKey.matches(Regex("[A-Z0-9_]+"))) { "constituent-airport-rules.tsv row ${index + 1}: invalid constituent_map_key '$mapKey'" }
                Entry(iso, type, value, mapKey)
            }
            val duplicate = entries.groupBy { Triple(it.iso, it.type, it.value) }.filterValues { it.size > 1 }.keys.firstOrNull()
            require(duplicate == null) { "constituent-airport-rules.tsv has two rules for $duplicate" }
            return ConstituentAirportRules(entries)
        }

        fun load(): ConstituentAirportRules {
            val stream = requireNotNull(ConstituentAirportRules::class.java.classLoader.getResourceAsStream(RESOURCE)) {
                "Required catalogue resource not found on classpath: $RESOURCE"
            }
            return parse(stream.use { String(it.readBytes(), StandardCharsets.UTF_8) })
        }
    }
}
