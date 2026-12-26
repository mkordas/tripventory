package io.tripventory.visits.domain

import io.tripventory.shared.domain.wrapped.WrappedSpan
import java.time.LocalDate
import kotlinx.datetime.toKotlinLocalDate

/** Validate the recorded endpoints, never fill a missing bound from an occurrence or display day. */
internal fun recordedSpan(precision: String, start: LocalDate?, end: LocalDate?, trip: Boolean = false): WrappedSpan? {
    if (start == null || end == null) return null
    val kind = VisitDatePrecision.entries.firstOrNull { it.name == precision } ?: return null
    when (kind) {
        VisitDatePrecision.UNKNOWN, VisitDatePrecision.APPROXIMATE, VisitDatePrecision.OPEN_ENDED -> return null
        else -> Unit
    }
    // Ordinary road trips carry two day-precision endpoints even when they last several days.
    val policy = if (trip && kind == VisitDatePrecision.EXACT_DAY) VisitDatePrecision.DATE_RANGE else kind
    return try {
        val (from, to) = VisitDateRange.normalize(policy, start, end)
        WrappedSpan(requireNotNull(from).toKotlinLocalDate(), requireNotNull(to).toKotlinLocalDate())
    } catch (_: IllegalArgumentException) {
        null
    }
}
