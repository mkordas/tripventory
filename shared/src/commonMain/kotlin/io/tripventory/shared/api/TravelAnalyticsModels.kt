package io.tripventory.shared.api

import kotlinx.serialization.Serializable

data class TravelAnalyticsQuery(
    val year: Int? = null, val month: Int? = null, val from: String? = null, val to: String? = null,
    val through: Int? = null, val compare: Boolean = false, val timeZone: String? = null,
)

@Serializable
data class TravelAnalyticsDto(
    val period: AnalyticsPeriodDto,
    val recordsStart: String?,
    val kinds: List<AnalyticsKindDto>,
    val continents: AnalyticsContinentsDto,
    val flights: AnalyticsFlightsDto,
    val comparison: AnalyticsComparisonDto?,
    val byYear: List<AnalyticsYearDto> = emptyList(),
)

@Serializable
data class AnalyticsPeriodDto(val kind: String, val from: String?, val to: String?)

@Serializable
data class AnalyticsKindDto(
    val kind: String, val inPeriod: Int, val new: Int, val revisited: Int,
    val firstUnknown: Int, val possible: Int, val undatedOnly: Int,
)

@Serializable
data class AnalyticsContinentsDto(val inPeriod: Int, val new: Int)

@Serializable
data class AnalyticsCoverageDto(val state: String, val missingCount: Int)

@Serializable
data class AnalyticsFlightsDto(
    val count: Int, val dateOnly: Int, val monthOnly: Int, val yearOnly: Int, val possible: Int,
    val distanceKm: Long, val distanceCoverage: AnalyticsCoverageDto, val minutesInAir: Long,
    val minutesCoverage: AnalyticsCoverageDto, val possibleDuplicates: Int,
)

@Serializable
data class AnalyticsSpanDto(val start: String, val end: String)

@Serializable
data class AnalyticsComparisonDto(
    val from: AnalyticsSpanDto, val to: AnalyticsSpanDto, val countries: Int, val newCountries: Int,
    val flights: Int, val newAirports: Int, val noEarlierRecords: Boolean,
    val earlierRecordsStart: String?, val earlierFullYear: AnalyticsYearDto?,
)

@Serializable
data class AnalyticsYearDto(val year: Int, val countries: Int, val newCountries: Int, val flights: Int)

@Serializable
data class TravelAnalyticsItemsDto(val items: List<AnalyticsItemDto>, val nextCursor: String?)

@Serializable
data class AnalyticsSourceDto(val kind: String, val id: String)

@Serializable
data class AnalyticsItemDto(
    val kind: String, val status: String,
    val entityId: String? = null, val name: String? = null,
    val stays: Int? = null, val staysAtLeast: Boolean? = null, val movements: Int? = null,
    val firstDay: String? = null, val lastDay: String? = null,
    val unknownReason: String? = null, val sourceRef: AnalyticsSourceDto? = null,
    val activityId: String? = null, val departureSpan: AnalyticsSpanDto? = null,
    val datePrecision: String? = null, val originIata: String? = null, val destinationIata: String? = null,
    val diverted: Boolean? = null, val possibleDuplicate: Boolean? = null,
)
