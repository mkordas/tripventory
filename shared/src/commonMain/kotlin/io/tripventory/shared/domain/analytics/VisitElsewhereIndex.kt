package io.tripventory.shared.domain.analytics

import kotlinx.datetime.LocalDate

/** Shared, request-local index for annual country visits. A later stay is a return only if
 * another country's exact interval lies wholly in the open gap, not merely on a shared day.
 *
 * For every suffix ordered by start day, retain the two earliest ends from distinct countries.
 * After binary-searching the first start strictly after the gap begins, one of these two ends
 * is the earliest possible witness outside the current country. This avoids rebuilding an
 * O(history) start list for each country and scanning potentially long overlapping intervals.
 * Building the index is O(n log n); each valid gap query is O(log n). No cache survives the read.
 */
internal class VisitElsewhereIndex(evidence: List<AnalyticsEvidence>) {
    private val ordered = evidence.filter { it.exactDays && it.span != null }.sortedBy { it.span!!.start }
    private val earliestEnd = arrayOfNulls<AnalyticsEvidence>(ordered.size)
    private val otherEnd = arrayOfNulls<AnalyticsEvidence>(ordered.size)

    init {
        var first: AnalyticsEvidence? = null
        var second: AnalyticsEvidence? = null
        for (i in ordered.indices.reversed()) {
            val row = ordered[i]
            val firstBefore = first
            val secondBefore = second
            val end = row.span!!.end
            if (firstBefore == null || end < firstBefore.span!!.end) {
                if (firstBefore?.entityId != row.entityId) second = firstBefore
                first = row
            } else if (firstBefore.entityId != row.entityId &&
                (secondBefore == null || end < secondBefore.span!!.end)) {
                second = row
            }
            earliestEnd[i] = first
            otherEnd[i] = second
        }
    }

    fun between(entityId: String, from: LocalDate, to: LocalDate): Boolean {
        if (from >= to) return false
        // Comparator never returns zero: the insertion point is the first start > from.
        val index = -ordered.binarySearch { if (it.span!!.start <= from) -1 else 1 } - 1
        val first = earliestEnd.getOrNull(index) ?: return false
        val candidate = if (first.entityId == entityId) otherEnd[index] ?: return false else first
        val span = candidate.span!!
        if (span.end >= to) return false
        if (span.start < to) return true
        // Canonical spans cannot end before their start. Keep the prior bounded-scan semantics
        // defensively for malformed synthetic input rather than letting it prove a false return.
        var i = index
        while (i < ordered.size && ordered[i].span!!.start < to) {
            val item = ordered[i++]
            if (item.entityId != entityId && item.span!!.end < to) return true
        }
        return false
    }
}
