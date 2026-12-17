package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotEntryDto

/**
 * In-memory offline airport search over a snapshot: no network, deterministic order, diacritics ignored
 * ("krakow" finds Kraków, "lodz" finds Łódź). Ranking, best first: exact IATA, exact ICAO, IATA prefix,
 * city or name starting with the query (also at a word start), then any substring of city, IATA, name, ICAO or country.
 * Folding covers Latin scripts (including Vietnamese and decomposed accents); other scripts match only as typed.
 */
class AirportSearchIndex(airports: List<AirportSnapshotEntryDto>) {
    private class Row(val airport: AirportSnapshotEntryDto) {
        val iata = airport.iataCode.lowercase()
        val icao = airport.icaoCode?.lowercase().orEmpty()
        val city = foldForSearch(airport.cityName.orEmpty())
        val name = foldForSearch(airport.name)
        val country = foldForSearch(airport.countryName.orEmpty())
    }

    private val rows = airports.map(::Row)

    val size: Int get() = rows.size

    fun all(): List<AirportSnapshotEntryDto> = rows.map { it.airport }

    fun search(query: String, limit: Int = 8): List<AirportSnapshotEntryDto> {
        val q = foldForSearch(query).trim()
        if (q.isEmpty() || limit <= 0) return emptyList()
        AirportIataAliases.target(q)?.let { target ->
            val airport = rows.map { it.airport }.singleOrNull { target.matches(it.iataCode, it.icaoCode, it.lifecycleStatus) }
                ?: return emptyList()
            if (rows.any { it.iata == q && it.airport.geoEntityId != airport.geoEntityId }) return emptyList()
            return listOf(airport)
        }
        return rows.mapNotNull { row -> score(row, q).takeIf { it > 0 }?.let { it to row } }
            .sortedWith(
                compareByDescending<Pair<Int, Row>> { it.first }
                    .thenBy { it.second.airport.lifecycleStatus != "ACTIVE" }
                    .thenBy { it.second.iata }
                    .thenBy { it.second.airport.geoEntityId }
            )
            .take(limit)
            .map { it.second.airport }
    }

    private fun score(row: Row, q: String): Int = when {
        row.iata == q -> 100
        row.icao == q -> 95
        row.iata.startsWith(q) -> 80
        startsAtWord(row.city, q) -> 70
        startsAtWord(row.name, q) -> 60
        row.icao.startsWith(q) -> 55
        row.city.contains(q) -> 40
        row.iata.contains(q) -> 35
        row.name.contains(q) -> 30
        row.icao.contains(q) -> 25
        row.country.contains(q) -> 10
        else -> 0
    }

    private fun startsAtWord(text: String, q: String): Boolean =
        text.startsWith(q) || text.contains(" $q") || text.contains("-$q")

    companion object {
        private val folds: Map<Char, String> = buildMap {
            fun add(target: String, chars: String) = chars.forEach { put(it, target) }
            add("a", "àáâãäåāăąǎ"); add("c", "çćĉċč"); add("d", "ďđð"); add("e", "èéêëēĕėęě")
            add("g", "ĝğġģ"); add("h", "ĥħ"); add("i", "ìíîïĩīĭįıǐ"); add("j", "ĵ"); add("k", "ķ")
            add("l", "ĺļľŀł"); add("n", "ñńņňŉ"); add("o", "òóôõöøōŏőǒ"); add("r", "ŕŗř")
            add("s", "śŝşšș"); add("t", "ţťŧț"); add("u", "ùúûüũūŭůűųǔ"); add("w", "ŵ")
            add("y", "ýÿŷỳỵỷỹ"); add("z", "źżž")
            add("a", "ạảấầẩẫậắằẳẵặ"); add("e", "ẹẻẽếềểễệ"); add("i", "ỉị"); add("o", "ơọỏốồổỗộớờởỡợ"); add("u", "ưụủứừửữự")
            add("ss", "ß"); add("ae", "æ"); add("oe", "œ"); add("th", "þ")
        }

        fun foldForSearch(value: String): String = buildString(value.length) {
            // Combining marks (U+0300..U+036F) are dropped so decomposed input and "İ" (i + combining dot) also match.
            value.lowercase().forEach { if (it !in '\u0300'..'\u036f') append(folds[it] ?: it) }
        }
    }
}
