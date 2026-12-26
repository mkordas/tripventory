package io.tripventory.compose.timeline

import io.tripventory.compose.wrapped.flightSpan
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan

/** The studio includes whole activities in a continuous interval, never an arbitrary subset. */
internal fun LogbookEntryDto.wrapSpan(): WrappedSpan? {
    if (datePrecision in listOf("MONTH", "YEAR", "UNKNOWN", "APPROXIMATE", "OPEN_ENDED")) return null
    return when {
        kind == "FLIGHT" -> flightSpan(occurredOn, endsOn)
        kind == "TRIP" || datePrecision == "DATE_RANGE" -> WrappedSpan.of(occurredOn, endsOn)
        else -> WrappedSpan.of(occurredOn, endsOn ?: occurredOn)
    }
}

/** Only offer rows whose entire recorded interval is available to the studio. */
internal fun List<LogbookEntryDto>.selectableActivities(cached: Map<String, WrappedSpan>): Map<String, WrappedSpan> =
    mapNotNull { entry ->
        val span = entry.wrapSpan() ?: return@mapNotNull null
        if (cached[entry.activityId] == span) entry.activityId to span else null
    }.toMap()

internal data class WrapSelection(val first: WrappedSpan, val last: WrappedSpan? = null) {
    val range = WrappedRange(minOf(first.start, last?.start ?: first.start), maxOf(first.end, last?.end ?: first.end))

    fun select(span: WrappedSpan): WrapSelection? = when {
        last != null -> WrapSelection(span)
        first == span -> null
        else -> copy(last = span)
    }
}
