package io.tripventory.compose.timeline

import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.domain.wrapped.WrappedRange
import io.tripventory.shared.domain.wrapped.WrappedSpan

/** The studio includes whole activities in a continuous interval, never an arbitrary subset. */
internal fun LogbookEntryDto.wrapSpan(): WrappedSpan? {
    if (datePrecision in listOf("MONTH", "YEAR", "UNKNOWN")) return null
    return WrappedSpan.of(occurredOn, endsOn ?: occurredOn)
}

internal data class WrapSelection(val first: WrappedSpan, val last: WrappedSpan? = null) {
    val range = WrappedRange(minOf(first.start, last?.start ?: first.start), maxOf(first.end, last?.end ?: first.end))

    fun select(span: WrappedSpan): WrapSelection? = when {
        last != null -> WrapSelection(span)
        first == span -> null
        else -> copy(last = span)
    }
}
