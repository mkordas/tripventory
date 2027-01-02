package io.tripventory.shared.domain.fingerprint

import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import kotlinx.datetime.LocalDate

/** First recorded visit of one country: some day from [from] to [until], or unknown when both are null. */
data class Discovery(
    val entityId: String,
    val from: LocalDate?,
    val until: LocalDate?,
    val earlierPossible: Boolean,
    val orderCertain: Boolean = false,
)

/**
 * Orders counted countries by their first recorded visit. It reads the same evidence as every other country figure and
 * decides nothing about what counts.
 *
 * Countries without a date come first: they are the unplaced start of the history, and a new journey must not move them.
 * Equal days fall back to the entity ID. That keeps the order stable, but it is a convention, so [Discovery.orderCertain]
 * stays false for it.
 */
object DiscoveryOrder {
    fun of(evidence: List<AnalyticsEvidence>, countries: Set<String>): List<Discovery> {
        val byCountry = evidence.filter { it.kind == AnalyticsKind.COUNTRY && it.entityId in countries }.groupBy { it.entityId }
        val found = countries.map { id ->
            val events = byCountry[id].orEmpty()
            val dated = events.mapNotNull { event -> event.span?.let { it.start to (if (event.exactDays) it.start else it.end) } }
            Discovery(id, dated.minOfOrNull { it.first }, dated.minOfOrNull { it.second }, dated.isNotEmpty() && dated.size < events.size)
        }.sortedWith(compareBy<Discovery>({ it.from != null }, { it.from }, { it.until }, { it.entityId }))
        val vague = found.any { it.from == null || it.earlierPossible }
        // Sorted by start, so everything before a country ends before it exactly when the latest end so far does.
        var latest: LocalDate? = null
        val before = found.map { item -> (latest == null || (item.from != null && latest!! < item.from)).also { item.until?.let { u -> latest = maxOf(latest ?: u, u) } } }
        return found.mapIndexed { index, item ->
            val next = found.getOrNull(index + 1)?.from
            item.copy(orderCertain = !vague && before[index] && (next == null || (item.until != null && item.until < next)))
        }
    }
}
