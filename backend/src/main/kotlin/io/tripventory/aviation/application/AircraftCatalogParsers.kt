package io.tripventory.aviation.application

/** One aircraft type from `catalogue/aircraft-types.tsv`, keyed by ICAO type designator. */
data class AircraftTypeEntry(
    val icao: String,
    val manufacturer: String,
    val family: String,
    val model: String,
    val propulsion: String,
    val produced: Int,
    val productionStatus: String,
    val classic: Boolean,
    val source: String
)

/** One airline (active or historic) from `catalogue/airlines.tsv`; [activeTo] is null while it still operates. */
data class AirlineEntry(
    val icao: String,
    val iata: String?,
    val name: String,
    val country: String,
    val activeFrom: Int,
    val activeTo: Int?,
    val source: String
)

private fun dataLines(text: String): List<Pair<Int, String>> =
    text.lineSequence().mapIndexed { i, line -> (i + 1) to line.trimEnd('\r') }
        .filter { it.second.isNotBlank() && !it.second.startsWith("#") }.toList() // keep real file line numbers for messages

/** Strict parser for `aircraft-types.tsv`: a bad row fails loudly, because a skipped type would silently change a rarity tier. */
object AircraftCatalog {
    private const val FILE = "aircraft-types.tsv"
    private val header = listOf("icao", "manufacturer", "family", "model", "propulsion", "produced", "production_status", "classic", "source")
    private val propulsions = setOf("JET", "TURBOPROP", "PISTON")
    private val statuses = setOf("IN_PRODUCTION", "OUT_OF_PRODUCTION")

    fun parse(text: String): List<AircraftTypeEntry> {
        val lines = dataLines(text)
        if (lines.isEmpty()) return emptyList()
        require(lines.first().second.split('\t') == header) { "Unexpected $FILE header" }
        val seen = mutableSetOf<String>()
        return lines.drop(1).map { (n, line) ->
            val r = line.split('\t').map { it.trim() }
            require(r.size == header.size) { "$FILE row $n: expected ${header.size} columns" }
            val icao = r[0].uppercase()
            require(Regex("[A-Z0-9]{2,4}").matches(icao)) { "$FILE row $n: bad ICAO type designator" }
            require(seen.add(icao)) { "$FILE row $n: duplicate $icao" }
            listOf(1, 2, 3, 8).forEach { require(r[it].isNotEmpty()) { "$FILE row $n: missing ${header[it]}" } }
            require(r[4] in propulsions) { "$FILE row $n: bad propulsion" }
            val produced = r[5].toIntOrNull()?.takeIf { it >= 0 } ?: throw IllegalArgumentException("$FILE row $n: bad produced count")
            require(r[6] in statuses) { "$FILE row $n: bad production_status" }
            require(r[7] == "true" || r[7] == "false") { "$FILE row $n: classic must be true or false" }
            require(!(r[7] == "true" && r[6] == "IN_PRODUCTION")) { "$FILE row $n: an in-production type cannot be a retired classic" }
            AircraftTypeEntry(icao, r[1], r[2], r[3], r[4], produced, r[6], r[7] == "true", r[8])
        }
    }
}

/** Strict parser for `airlines.tsv`; rows are identified by `(icao, active_from)` because an ICAO designator can be reused. */
object AirlineCatalog {
    private const val FILE = "airlines.tsv"
    private val header = listOf("icao", "iata", "name", "country", "active_from", "active_to", "source")

    fun parse(text: String): List<AirlineEntry> {
        val lines = dataLines(text)
        if (lines.isEmpty()) return emptyList()
        require(lines.first().second.split('\t') == header) { "Unexpected $FILE header" }
        val seen = mutableSetOf<Pair<String, Int>>()
        return lines.drop(1).map { (n, line) ->
            val r = line.split('\t').map { it.trim() }
            require(r.size == header.size) { "$FILE row $n: expected ${header.size} columns" }
            val icao = r[0].uppercase()
            require(Regex("[A-Z0-9]{3}").matches(icao)) { "$FILE row $n: bad ICAO designator" }
            val iata = r[1].uppercase().takeIf { it.isNotEmpty() }?.also { require(Regex("[A-Z0-9]{2}").matches(it)) { "$FILE row $n: bad IATA designator" } }
            require(r[2].isNotEmpty()) { "$FILE row $n: missing name" }
            require(Regex("[A-Z]{2}").matches(r[3])) { "$FILE row $n: bad ISO country" }
            val from = r[4].toIntOrNull()?.takeIf { it in 1900..2100 } ?: throw IllegalArgumentException("$FILE row $n: bad active_from")
            val to = if (r[5].isEmpty()) null else (r[5].toIntOrNull()?.takeIf { it in from..2100 } ?: throw IllegalArgumentException("$FILE row $n: bad active_to"))
            require(r[6].isNotEmpty()) { "$FILE row $n: missing source" }
            require(seen.add(icao to from)) { "$FILE row $n: duplicate $icao/$from" }
            AirlineEntry(icao, iata, r[2], r[3], from, to, r[6])
        }
    }
}
