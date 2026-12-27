package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.wrapped.WrappedSpan

/** No inferred date: an absent, invalid or reversed recorded interval is undated. */
internal data class AnalyticsFactDate(val span: WrappedSpan?, val exactDays: Boolean)

internal fun visitFactDate(fact: DirectVisitFact): AnalyticsFactDate {
    // Shared JDBC recordedSpan already validates all persisted precision intervals.
    // Never reconstruct one from a legacy occurrence/display day or an incomplete bound.
    val span = fact.recordedSpan ?: return AnalyticsFactDate(null, false)
    val exact = fact.precision == "EXACT_DAY" ||
        (fact.precision == "DATE_RANGE" && fact.dateSemantics == "DURATION")
    return AnalyticsFactDate(span, exact)
}

internal fun stopFactDate(fact: TripStopFact): AnalyticsFactDate {
    val ownStart = fact.stopStartsOn ?: fact.stopEndsOn
    val ownEnd = fact.stopEndsOn ?: fact.stopStartsOn
    if (ownStart != null && ownEnd != null) {
        return AnalyticsFactDate(WrappedSpan(ownStart, ownEnd).takeIf { ownStart <= ownEnd },
            fact.stopStartsOn != null && fact.stopEndsOn != null && ownStart <= ownEnd)
    }
    val tripStart = fact.tripStartsOn
    val tripEnd = fact.tripEndsOn
    return AnalyticsFactDate(if (tripStart != null && tripEnd != null && tripStart <= tripEnd) WrappedSpan(tripStart, tripEnd) else null, false)
}
