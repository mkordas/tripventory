package io.tripventory.shared.domain.analytics

import io.tripventory.shared.domain.wrapped.WrappedSpan

enum class AnalyticsKind { COUNTRY, AIRPORT, CITY, UNESCO, SIGHT }

enum class AnalyticsDatePrecision {
    EXACT_INSTANT,
    EXACT_DAY,
    DATE_ONLY,
    DATE_RANGE,
    MONTH,
    YEAR,
    UNKNOWN,
}

data class AnalyticsSource(
    val kind: AnalyticsKind,
    val id: String,
    /** The authoritative fact type even when the credited entity is a propagated ancestor. */
    val factKind: io.tripventory.shared.domain.footprint.EvidenceSourceKind? = null,
)

data class AnalyticsEvidence(
    val entityId: String,
    val kind: AnalyticsKind,
    val span: WrappedSpan?,
    val exactDays: Boolean,
    val source: AnalyticsSource,
)

data class AnalyticsFlight(
    val segmentId: String,
    val departureSpan: io.tripventory.shared.domain.wrapped.WrappedSpan,
    val datePrecision: AnalyticsDatePrecision,
    val originAirportId: String,
    val destinationAirportId: String?,
    val distanceKm: Double?,
    val airMinutes: Int?,
    val flightNumber: String?,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val diverted: Boolean = false,
)

data class AnalyticsFacts(
    val evidence: List<AnalyticsEvidence> = emptyList(),
    val flights: List<AnalyticsFlight> = emptyList(),
    val continentsOf: Map<String, Set<String>> = emptyMap(),
)
