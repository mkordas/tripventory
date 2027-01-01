package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Explicit period selection; all dates are local calendar dates, never device-shifted events. */
@Serializable
data class TravelAnalyticsPeriodRequest(
    val year: Int? = null, val month: Int? = null, val from: String? = null,
    val to: String? = null, val through: Int? = null,
)

@Serializable
data class TravelAnalyticsPeriodDto(val kind: String, val from: String? = null, val to: String? = null)
@Serializable
data class TravelAnalyticsRangeDto(val from: String, val to: String)
@Serializable
data class TravelAnalyticsKindDto(
    val kind: String, val inPeriod: Int, val new: Int, val revisited: Int,
    val firstUnknown: Int, val possible: Int, val undatedOnly: Int,
)
@Serializable
data class TravelAnalyticsContinentsDto(val inPeriod: Int, val new: Int)
@Serializable
data class TravelAnalyticsCoverageDto(val state: String, val missingCount: Int)
@Serializable
data class TravelAnalyticsFlightsDto(
    val count: Int, val dateOnly: Int, val monthOnly: Int, val yearOnly: Int, val possible: Int,
    val distanceKm: Long, val distanceCoverage: TravelAnalyticsCoverageDto,
    val minutesInAir: Long, val minutesCoverage: TravelAnalyticsCoverageDto, val possibleDuplicates: Int,
)
@Serializable
data class TravelAnalyticsYearDto(val year: Int, val countries: Int, val newCountries: Int, val flights: Int)
@Serializable
data class TravelAnalyticsComparisonDto(
    val from: TravelAnalyticsRangeDto, val to: TravelAnalyticsRangeDto,
    val countries: Int, val newCountries: Int, val flights: Int, val newAirports: Int,
    val noEarlierRecords: Boolean, val earlierRecordsStart: String? = null,
    val earlierFullYear: TravelAnalyticsYearDto? = null,
)
@Serializable
data class TravelAnalyticsDto(
    val period: TravelAnalyticsPeriodDto, val recordsStart: String? = null, val kinds: List<TravelAnalyticsKindDto>,
    val continents: TravelAnalyticsContinentsDto, val flights: TravelAnalyticsFlightsDto,
    val comparison: TravelAnalyticsComparisonDto? = null, val byYear: List<TravelAnalyticsYearDto> = emptyList(),
)
@Serializable
data class TravelAnalyticsSourceRefDto(val kind: String, val id: String)

/** A discriminated row (kind=FLIGHT uses activityId and departureSpan, all other kinds use entityId). */
@Serializable
data class TravelAnalyticsItemDto(
    val kind: String, val status: String,
    val entityId: String? = null, val name: String? = null, val stays: Int? = null,
    val staysAtLeast: Boolean? = null, val movements: Int? = null,
    val firstDay: String? = null, val lastDay: String? = null, val unknownReason: String? = null,
    val sourceRef: TravelAnalyticsSourceRefDto? = null,
    val activityId: String? = null, val departureSpan: TravelAnalyticsRangeDto? = null,
    val datePrecision: String? = null, val originIata: String? = null, val destinationIata: String? = null,
    val diverted: Boolean? = null, val possibleDuplicate: Boolean? = null,
    /** COUNTRY rows of one year only: separate visits in order, when there are several or a record is less precise than a day. */
    val visits: List<TravelAnalyticsRangeDto>? = null,
)
@Serializable
data class TravelAnalyticsItemsDto(val items: List<TravelAnalyticsItemDto>, val nextCursor: String? = null)
