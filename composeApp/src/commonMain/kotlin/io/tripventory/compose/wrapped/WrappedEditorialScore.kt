package io.tripventory.compose.wrapped

import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.domain.wrapped.WrappedPlace

internal data class WrappedEditorialScore(
    val ratedCount: Int,
    val visitedCount: Int,
    val averageTenths: Int,
)

/** Count only canonical explicit attraction visits whose full recorded interval belongs to the selected year. */
internal fun selectedEditorialVisitIds(places: List<WrappedPlace>, year: Int): Set<String> =
    places.asSequence()
        .filter { it.span?.let { span -> span.start.year == year && span.end.year == year } == true }
        .map { it.id }
        .toSet()

/** Current catalogue values only. Keep exact numerators until the one display rounding step. */
internal fun wrappedEditorialScore(ids: Set<String>, scores: Map<String, SightScore>): WrappedEditorialScore? {
    val rated = ids.mapNotNull { scores[it]?.takeIf { score -> score.status == SightScoreStatus.REVIEWED } }
    if (rated.isEmpty()) return null
    val numerator = rated.sumOf { it.totalTenThousandths.toLong() }
    val averageTenths = ((numerator + rated.size * 500L) / (rated.size * 1_000L)).toInt()
    return WrappedEditorialScore(rated.size, ids.size, averageTenths)
}
