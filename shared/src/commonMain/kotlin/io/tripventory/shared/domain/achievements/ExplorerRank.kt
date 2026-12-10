package io.tripventory.shared.domain.achievements

/**
 * Explorer Rank (TV-290, `OD-12`): a named level derived at read time from total `TP` only.
 * Never stored, never a leaderboard position; it depends on no other signal, so it cannot disagree with the TP shown beside it.
 * [minTp] is the inclusive lower bound; a user with no TP has no rank (null), never a "zero" rank.
 */
enum class ExplorerRank(val minTp: Int) {
    TRAVELLER(1),
    VOYAGER(500),
    PATHFINDER(2_500),
    TRAILBLAZER(10_000),
    GLOBETROTTER(30_000),
    LEGEND(75_000);

    companion object {
        fun of(totalTp: Int): ExplorerRank? = entries.lastOrNull { totalTp >= it.minTp }
    }
}
