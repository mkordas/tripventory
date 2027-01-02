package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStats
import io.tripventory.shared.explore.UnescoKind

/** Public catalogue decoration only. No visit, Want, coordinates or evidence identifiers leave the ledger. */
data class WrappedStamp(
    val name: String,
    val artKey: String?,
    val categoryCode: String?,
    val unescoKind: UnescoKind?,
    val rarity: RarityTier?,
)

/** Local Studio extension. Server share links and video have independent, narrower fact contracts. */
class WrappedExplore(
    private val places: List<ExplorePlace>, private val state: ExploreState,
    /** A stamp is only shown with its own artwork; a placeholder is never put on a card. */
    private val hasArt: (String?) -> Boolean = { true },
) {
    // Only visit years belong on the period rail. An unfulfilled Want must never add a year.
    val years = ExploreStats.eraYears(places, state.copy(wantEpisodesByPlace = emptyMap()))

    fun slides(year: Int? = null, range: WrappedRange? = null): List<WrappedSlide> {
        require(year == null || range == null)
        val bounds = year?.let { WrappedSpan.year(it) } ?: range?.let { WrappedSpan(it.start, it.end) }
        val period = bounds?.let { ExploreStats.periodSummary(places, state, it.start, it.end) }
        val lifetime = if (bounds == null) ExploreStats.snapshot(places, state) else null
        val ids = period?.visitedPlaceIds ?: requireNotNull(lifetime).inkedPlaceIds
        val uncertain = period?.uncertainPlaceIds.orEmpty().size
        val uncertainDreams = period?.uncertainFulfilledDreamEpisodeIds.orEmpty().size
        val dreams = (period?.fulfilledDreams ?: requireNotNull(lifetime).fulfilledDreams).size
        if (ids.isEmpty() && uncertain == 0 && dreams == 0 && uncertainDreams == 0) return emptyList()
        val rarest = period?.rarestInked ?: lifetime?.rarestInked
        val date = when {
            year != null -> WrappedValue.Year(year)
            range != null -> WrappedValue.DateRange(range.start, range.end)
            else -> null
        }?.let { WrappedLine("wrapped.line.period", it, WrappedLineKind.DATE) }
        fun count(key: String, n: Int) = WrappedLine(key, WrappedValue.Count(n.toLong()), WrappedLineKind.FIGURE)
        val facts = buildList {
            add(count(if (period == null) "wrapped.line.inked" else "wrapped.line.places_visited", ids.size))
            if (period != null) add(count("wrapped.line.new_ink", period.newlyInkedPlaceIds.size))
            add(count("explore.ledger_kpi_fulfilled", dreams))
            if (rarest != null) add(WrappedLine("explore.ledger_rarest", WrappedValue.Text(rarest.name), WrappedLineKind.NAME))
            if (uncertain > 0) add(count("wrapped.line.unplaced", uncertain))
            if (uncertainDreams > 0) add(count("wrapped.line.unplaced_dreams", uncertainDreams))
        }
        // Keep every illustrated place, including unclassified ones. Use the ledger's tiebreak winner first.
        val pages = places.filter { it.id in ids && hasArt(it.artKey) }.distinctBy { it.id }
            .sortedWith(compareByDescending<ExplorePlace> { it.id == rarest?.id }.thenBy { it.name }.thenBy { it.id })
            .chunked(6)
        return buildList {
            add(WrappedSlide(WrappedSlideKind.EXPLORE, subject = date, lines = facts))
            pages.forEachIndexed { index, page ->
                val pageNumber = WrappedValue.Progress(index + 1, pages.size)
                add(WrappedSlide(
                    WrappedSlideKind.STAMP_SHEET, subject = date,
                    lines = listOf(WrappedLine("wrapped.line.page", pageNumber, WrappedLineKind.FIGURE)),
                    stamps = page.map { WrappedStamp(it.name, it.artKey, it.categoryCode, it.unescoKind, it.rarity) },
                ))
            }
        }
    }
}
