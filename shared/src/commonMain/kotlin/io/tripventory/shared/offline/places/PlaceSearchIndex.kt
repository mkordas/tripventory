package io.tripventory.shared.offline.places

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportSearchIndex

/**
 * In-memory diacritic-insensitive prefix index over the offline places snapshot (~8,000+ cities + World Sets).
 *
 * Uses a sorted posting list with binary search so every keystroke inspects only the matching prefix slice
 * (`O(log P + K)`) instead of scanning the entire catalogue. Diacritics are folded ("krakow" -> Kraków,
 * "lodz" -> Łódź, "sao paulo" -> São Paulo, "zurich" -> Zürich).
 *
 * City entries are indexed strictly for search/pick (Trip stops and Check-Ins); non-curated cities carry no
 * rarity tier or World Set membership (OD-11).
 */
class PlaceSearchIndex(places: List<PlaceSnapshotEntryDto>) {
    private class Name(value: String) {
        val folded = fold(value)
        val words = tokenize(folded)
        val normalized = words.joinToString(" ")
    }

    private class Row(val place: PlaceSnapshotEntryDto) {
        /** The shown name first, then translations: "Rzym" finds Rome without a connection. */
        val names = place.allNames.map(::Name)
        val normalizedName = names.first().normalized
        val foldedCountry = fold(place.countryName.orEmpty())
        val countryWords = tokenize(foldedCountry)
        val normalizedCountry = countryWords.joinToString(" ")
        val countryIso3 = place.countryIso3?.lowercase().orEmpty()
    }

    private data class RankedRow(val score: Int, val row: Row)

    private val rankOrder = compareByDescending<RankedRow> { it.score }
        .thenBy { it.row.place.lifecycleStatus != "ACTIVE" }
        .thenByDescending { it.row.place.worldSetCodes.isNotEmpty() }
        .thenByDescending { it.row.place.searchRank ?: -1L }
        .thenBy { it.row.normalizedName }
        .thenBy { it.row.place.geoEntityId }

    private data class Posting(val key: String, val rowIndex: Int)

    private val rows: List<Row> = places.map(::Row)
    private val byId: Map<String, PlaceSnapshotEntryDto> = places.associateBy { it.geoEntityId }
    private val postings: List<Posting> = buildPostings(rows)

    val size: Int get() = rows.size

    fun all(): List<PlaceSnapshotEntryDto> = rows.map { it.place }

    fun findById(geoEntityId: String): PlaceSnapshotEntryDto? = byId[geoEntityId]

    fun search(query: String, entityType: String? = null, limit: Int = 12): List<PlaceSnapshotEntryDto> {
        val foldedQuery = fold(query).trim()
        if (foldedQuery.isEmpty() || limit <= 0 || rows.isEmpty()) return emptyList()
        val tokens = tokenize(foldedQuery)
        if (tokens.isEmpty()) return emptyList()
        val normalizedQuery = tokens.joinToString(" ")
        val expectedType = entityType?.trim()?.uppercase()?.takeIf(String::isNotEmpty)

        // Intersect candidate sets across tokens when multi-word; single-word uses one prefix slice.
        val candidateIndices = lookupCandidates(tokens)
        if (candidateIndices.isEmpty()) return emptyList()

        fun rankedRows(): Sequence<RankedRow> = candidateIndices.asSequence().mapNotNull { rowIndex ->
            val row = rows[rowIndex]
            if (expectedType != null && row.place.entityType != expectedType) return@mapNotNull null
            val score = score(row, normalizedQuery, tokens)
            if (score <= 0) null else RankedRow(score, row)
        }

        // For broad prefixes and normal autocomplete limits, keep at most the visible rows.
        // Leave bulk callers on the full sort instead of inserting into a large array repeatedly.
        if (limit > MAX_BOUNDED_RESULTS || candidateIndices.size <= limit) {
            return rankedRows().sortedWith(rankOrder).take(limit).map { it.row.place }.toList()
        }
        val best = ArrayList<RankedRow>(limit)
        for (ranked in rankedRows()) {
            if (best.size == limit && rankOrder.compare(ranked, best.last()) >= 0) continue
            var low = 0
            var high = best.size
            while (low < high) {
                val mid = (low + high) / 2
                // Insert after equal-ranked rows to match the stable full sort.
                if (rankOrder.compare(ranked, best[mid]) < 0) high = mid else low = mid + 1
            }
            if (best.size == limit) best.removeAt(best.lastIndex)
            best.add(low, ranked)
        }
        return best.map { it.row.place }
    }

    private fun lookupCandidates(tokens: List<String>): Set<Int> {
        // Pick the smallest prefix slice first when multiple tokens are entered (e.g. "paris fr" or "new york").
        var smallest: IntRange? = null
        var smallestSize = Int.MAX_VALUE
        for (token in tokens) {
            val range = prefixRange(token)
            val size = range.last - range.first + 1
            if (size <= 0) return emptySet()
            if (size < smallestSize) {
                smallest = range
                smallestSize = size
            }
        }
        val slice = smallest ?: return emptySet()
        val candidates = HashSet<Int>(minOf(smallestSize, rows.size))
        for (i in slice) candidates.add(postings[i].rowIndex)
        return candidates
    }

    private fun prefixRange(prefix: String): IntRange {
        val start = lowerBound(prefix)
        if (start >= postings.size || !postings[start].key.startsWith(prefix)) return IntRange.EMPTY
        var end = start
        while (end + 1 < postings.size && postings[end + 1].key.startsWith(prefix)) end++
        return start..end
    }

    private fun lowerBound(prefix: String): Int {
        var lo = 0
        var hi = postings.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (postings[mid].key < prefix) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun score(row: Row, normalizedQuery: String, tokens: List<String>): Int =
        row.names.maxOf { score(row, it, normalizedQuery, tokens) }

    private fun score(row: Row, name: Name, normalizedQuery: String, tokens: List<String>): Int {
        // Verify every query token matches a prefix of at least one word in name, country, or ISO3.
        var nameHits = 0
        var countryHits = 0
        for (token in tokens) {
            val inName = name.words.any { it.startsWith(token) } || name.normalized.startsWith(token)
            val inCountry = row.countryWords.any { it.startsWith(token) } ||
                row.normalizedCountry.startsWith(token) ||
                row.countryIso3.startsWith(token)
            if (!inName && !inCountry) return 0
            if (inName) nameHits++ else countryHits++
        }
        return when {
            name.normalized == normalizedQuery -> 100
            name.normalized.startsWith(normalizedQuery) -> 90
            tokens.size > 1 && nameHits == tokens.size -> 80
            tokens.size == 1 && nameHits == 1 -> 70
            nameHits > 0 && countryHits > 0 -> 60
            row.normalizedCountry == normalizedQuery || row.countryIso3 == normalizedQuery -> 30
            countryHits > 0 -> 20
            else -> 0
        }
    }

    companion object {
        private const val MAX_BOUNDED_RESULTS = 64

        fun fold(value: String): String = AirportSearchIndex.foldForSearch(value)

        private fun tokenize(folded: String): List<String> {
            val out = mutableListOf<String>()
            val current = StringBuilder()
            for (ch in folded) {
                if (ch.isLetterOrDigit()) {
                    current.append(ch)
                } else if (current.isNotEmpty()) {
                    out += current.toString()
                    current.clear()
                }
            }
            if (current.isNotEmpty()) out += current.toString()
            return out
        }

        private fun buildPostings(rows: List<Row>): List<Posting> {
            val postings = ArrayList<Posting>(rows.size * 3)
            rows.forEachIndexed { index, row ->
                val added = HashSet<String>()
                fun addKey(key: String) {
                    if (key.isNotEmpty() && added.add(key)) postings += Posting(key, index)
                }
                row.names.forEach { name ->
                    addKey(name.folded)
                    name.words.forEach(::addKey)
                }
                addKey(row.foldedCountry)
                row.countryWords.forEach(::addKey)
                addKey(row.countryIso3)
            }
            postings.sortWith(compareBy<Posting> { it.key }.thenBy { it.rowIndex })
            return postings
        }
    }
}
