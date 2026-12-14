package io.tripventory.shared.explore

/** UNESCO classification is an independent facet, never a replacement for attraction categories or rarity. */
object UnescoKindFacet {
    val allKinds: Set<UnescoKind> = UnescoKind.entries.toSet()

    /** Apply a selection without changing status, country, category, rarity, text, viewport or sort. Empty clears the facet. */
    fun apply(query: ExploreQuery, selected: Set<UnescoKind>): ExploreQuery =
        query.copy(filter = query.filter.copy(unescoKinds = selected))

    /** Counts for the classified UNESCO choices in the same scope, ignoring only the current UNESCO kind selection. */
    fun counts(index: ExploreIndex, query: ExploreQuery, state: ExploreState): Map<UnescoKind, Int> {
        val ids = index.query(apply(query, allKinds), state).ids
        val counts = ids.mapNotNull { index.findById(it)?.unescoKind }.groupingBy { it }.eachCount()
        return UnescoKind.entries.associateWith { counts[it] ?: 0 }
    }
}
