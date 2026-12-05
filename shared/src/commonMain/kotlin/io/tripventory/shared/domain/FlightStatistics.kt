package io.tripventory.shared.domain

import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Validated WGS-84 geographic coordinate pair in decimal degrees.
 */
data class GeoCoordinate(
    val latitude: Double,
    val longitude: Double
) {
    init {
        require(latitude.isFinite() && latitude in -90.0..90.0) {
            "Latitude must be finite and within [-90, 90]"
        }
        require(longitude.isFinite() && longitude in -180.0..180.0) {
            "Longitude must be finite and within [-180, 180]"
        }
    }

    companion object {
        fun fromNullable(latitude: Double?, longitude: Double?): GeoCoordinate? {
            if (latitude == null || longitude == null) return null
            if (!latitude.isFinite() || !longitude.isFinite()) return null
            if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
            return GeoCoordinate(latitude, longitude)
        }
    }
}

/**
 * Deterministic airport-to-airport great-circle distance estimator.
 *
 * Uses the Haversine formula over the IUGG mean Earth radius (6,371.0088 km), matching the
 * straight-line constant used elsewhere in Tripventory. Values represent an airport-to-airport
 * great-circle estimate, never actual flown GPS/airway distance.
 */
object FlightDistanceCalculator {
    const val MEAN_EARTH_RADIUS_KM: Double = 6371.0088
    const val METHODOLOGY_CODE: String = "AIRPORT_GREAT_CIRCLE_HAVERSINE_ESTIMATE"
    const val UNIT_KM: String = "km"
    const val COORDINATE_SOURCE_CODE: String = "CANONICAL_AIRPORT_CATALOGUE"
    const val YEAR_ATTRIBUTION_POLICY_CODE: String = "EFFECTIVE_DEPARTURE_IN_ACCOUNT_TIMEZONE"
    const val DIVERTED_ROUTE_POLICY_CODE: String = "ORIGIN_TO_ACTUAL_DESTINATION_WHEN_KNOWN"

    fun greatCircleKm(origin: GeoCoordinate, destination: GeoCoordinate): Double {
        if (origin == destination) return 0.0
        val lat1 = origin.latitude.toRadians()
        val lat2 = destination.latitude.toRadians()
        val dLat = (destination.latitude - origin.latitude).toRadians()
        val dLon = (destination.longitude - origin.longitude).toRadians()

        val sinLat = sin(dLat / 2.0)
        val sinLon = sin(dLon / 2.0)
        val haversine = sinLat * sinLat + cos(lat1) * cos(lat2) * sinLon * sinLon
        val clamped = min(1.0, max(0.0, haversine))
        return 2.0 * MEAN_EARTH_RADIUS_KM * asin(sqrt(clamped))
    }

    fun tryGreatCircleKm(
        originLatitude: Double?,
        originLongitude: Double?,
        destinationLatitude: Double?,
        destinationLongitude: Double?
    ): Double? {
        val origin = GeoCoordinate.fromNullable(originLatitude, originLongitude) ?: return null
        val destination = GeoCoordinate.fromNullable(destinationLatitude, destinationLongitude) ?: return null
        return greatCircleKm(origin, destination)
    }

    private fun Double.toRadians(): Double = this * PI / 180.0
}

enum class FlightLifecycleStatus {
    PLANNED,
    COMPLETED,
    CANCELLED,
    DIVERTED,
    UNCONFIRMED;

    companion object {
        fun fromApi(value: String): FlightLifecycleStatus =
            entries.firstOrNull { it.name == value }
                ?: throw IllegalArgumentException("Unsupported flight status: $value")
    }
}

/**
 * Explicit dashboard and statistics eligibility policy for each flight lifecycle state.
 */
enum class FlightDistanceEligibility {
    COUNTED_AS_FLOWN,
    PLANNED_NOT_FLOWN,
    UNCONFIRMED_REVIEW_REQUIRED,
    EXCLUDED_CANCELLED
}

/**
 * Explains how a single flight segment's distance estimate was derived (or why it is unavailable).
 */
enum class FlightRouteDistanceBasis {
    SCHEDULED_ROUTE,
    DIVERTED_ACTUAL_ROUTE,
    DIVERTED_MISSING_ACTUAL_COORDINATES,
    MISSING_AIRPORT_COORDINATES,
    EXCLUDED_CANCELLED
}

/**
 * Minimal, canonical-ID-backed flight segment input for deterministic statistics aggregation.
 *
 * Airports are identified by canonical `geo_entity_id` rather than current IATA code so closed or
 * historical airports remain countable after their IATA code is retired or reassigned.
 */
data class FlightSegmentSnapshot(
    val activityId: String,
    val status: FlightLifecycleStatus,
    val effectiveYear: Int,
    val originAirportId: String,
    val originCoordinates: GeoCoordinate?,
    val scheduledDestinationAirportId: String,
    val scheduledDestinationCoordinates: GeoCoordinate?,
    val actualDestinationAirportId: String? = null,
    val actualDestinationCoordinates: GeoCoordinate? = null,
    val effectiveMonth: Int = 1
) {
    init {
        require(activityId.isNotBlank()) { "Activity ID must not be blank" }
        require(originAirportId.isNotBlank()) { "Origin airport ID must not be blank" }
        require(scheduledDestinationAirportId.isNotBlank()) { "Scheduled destination airport ID must not be blank" }
        require(effectiveMonth in 1..12) { "Effective month must be between 1 and 12" }
    }
}

data class EvaluatedFlightSegment(
    val activityId: String,
    val status: FlightLifecycleStatus,
    val eligibility: FlightDistanceEligibility,
    val effectiveYear: Int,
    val distanceKm: Double?,
    val scheduledDistanceKm: Double?,
    val routeBasis: FlightRouteDistanceBasis,
    val effectiveMonth: Int = 1
)

/**
 * Deterministic monthly flight activity bucket for a calendar year (month 1..12).
 * Empty months are always emitted with zero counts and 0.0 km so charts and recaps
 * render a complete 12-month series without gaps.
 */
data class MonthlyFlightActivity(
    val month: Int,
    val completedFlightCount: Int,
    val divertedFlightCount: Int,
    val plannedFlightCount: Int,
    val unconfirmedFlightCount: Int,
    val cancelledFlightCount: Int,
    val flownDistanceKm: Double,
    val flownSegmentsMissingCoordinates: Int
) {
    init {
        require(month in 1..12) { "Month must be between 1 and 12" }
    }

    val isPartialFlownDistance: Boolean
        get() = flownSegmentsMissingCoordinates > 0
}

data class FlightPeriodStatistics(
    val completedFlightCount: Int,
    val completedOnScheduledRouteCount: Int,
    val divertedFlightCount: Int,
    val plannedFlightCount: Int,
    val unconfirmedFlightCount: Int,
    val cancelledFlightCount: Int,
    val flownDistanceKm: Double,
    val plannedDistanceKm: Double,
    val unconfirmedDistanceKm: Double,
    val flownSegmentsWithDistance: Int,
    val flownSegmentsMissingCoordinates: Int,
    val plannedSegmentsWithDistance: Int,
    val plannedSegmentsMissingCoordinates: Int,
    val unconfirmedSegmentsWithDistance: Int,
    val unconfirmedSegmentsMissingCoordinates: Int
) {
    val isPartialFlownDistance: Boolean
        get() = flownSegmentsMissingCoordinates > 0

    val totalRecordedFlights: Int
        get() = completedFlightCount + plannedFlightCount + unconfirmedFlightCount + cancelledFlightCount
}

data class FlightDistanceMethodology(
    val methodCode: String = FlightDistanceCalculator.METHODOLOGY_CODE,
    val earthRadiusKm: Double = FlightDistanceCalculator.MEAN_EARTH_RADIUS_KM,
    val unit: String = FlightDistanceCalculator.UNIT_KM,
    val isActualFlownGpsDistance: Boolean = false,
    val coordinateSource: String = FlightDistanceCalculator.COORDINATE_SOURCE_CODE,
    val yearAttributionPolicy: String = FlightDistanceCalculator.YEAR_ATTRIBUTION_POLICY_CODE,
    val divertedRoutePolicy: String = FlightDistanceCalculator.DIVERTED_ROUTE_POLICY_CODE
)

data class FlightStatisticsSummary(
    val referenceYear: Int,
    val timeZoneId: String,
    val currentYear: FlightPeriodStatistics,
    val allTime: FlightPeriodStatistics,
    val methodology: FlightDistanceMethodology = FlightDistanceMethodology(),
    val monthlyActivity: List<MonthlyFlightActivity> = emptyList(),
    val availableYears: List<Int> = emptyList()
)

/**
 * Pure deterministic aggregator for flight-distance statistics and lifecycle eligibility.
 *
 * Key invariants:
 * - Each flight segment (`activityId`) is counted at most once (multi-leg itineraries consist of
 *   independent segments and are never double-counted).
 * - `COMPLETED` and `DIVERTED` flights contribute to flown air distance and completed count.
 * - `DIVERTED` flights use `origin -> actualDestination` when actual destination coordinates are
 *   available, preserving the scheduled route for audit and reporting missing coordinates rather
 *   than silently substituting the unflown scheduled destination.
 * - `PLANNED` and `UNCONFIRMED` flights are aggregated into separate buckets and never silently
 *   mixed into flown totals.
 * - `CANCELLED` flights are excluded from all distance totals and tracked only in `cancelledFlightCount`.
 */
object FlightStatisticsAggregator {
    fun eligibilityFor(status: FlightLifecycleStatus): FlightDistanceEligibility = when (status) {
        FlightLifecycleStatus.COMPLETED, FlightLifecycleStatus.DIVERTED -> FlightDistanceEligibility.COUNTED_AS_FLOWN
        FlightLifecycleStatus.PLANNED -> FlightDistanceEligibility.PLANNED_NOT_FLOWN
        FlightLifecycleStatus.UNCONFIRMED -> FlightDistanceEligibility.UNCONFIRMED_REVIEW_REQUIRED
        FlightLifecycleStatus.CANCELLED -> FlightDistanceEligibility.EXCLUDED_CANCELLED
    }

    fun evaluateSegment(segment: FlightSegmentSnapshot): EvaluatedFlightSegment {
        val eligibility = eligibilityFor(segment.status)
        val scheduledDistanceKm = if (segment.originCoordinates != null && segment.scheduledDestinationCoordinates != null) {
            FlightDistanceCalculator.greatCircleKm(segment.originCoordinates, segment.scheduledDestinationCoordinates)
        } else {
            null
        }

        return when (segment.status) {
            FlightLifecycleStatus.CANCELLED -> EvaluatedFlightSegment(
                activityId = segment.activityId,
                status = segment.status,
                eligibility = eligibility,
                effectiveYear = segment.effectiveYear,
                distanceKm = null,
                scheduledDistanceKm = scheduledDistanceKm,
                routeBasis = FlightRouteDistanceBasis.EXCLUDED_CANCELLED,
                effectiveMonth = segment.effectiveMonth
            )

            FlightLifecycleStatus.DIVERTED -> {
                val actualOrigin = segment.originCoordinates
                val actualDestination = segment.actualDestinationCoordinates
                if (actualOrigin != null && segment.actualDestinationAirportId != null && actualDestination != null) {
                    EvaluatedFlightSegment(
                        activityId = segment.activityId,
                        status = segment.status,
                        eligibility = eligibility,
                        effectiveYear = segment.effectiveYear,
                        distanceKm = FlightDistanceCalculator.greatCircleKm(actualOrigin, actualDestination),
                        scheduledDistanceKm = scheduledDistanceKm,
                        routeBasis = FlightRouteDistanceBasis.DIVERTED_ACTUAL_ROUTE,
                        effectiveMonth = segment.effectiveMonth
                    )
                } else {
                    EvaluatedFlightSegment(
                        activityId = segment.activityId,
                        status = segment.status,
                        eligibility = eligibility,
                        effectiveYear = segment.effectiveYear,
                        distanceKm = null,
                        scheduledDistanceKm = scheduledDistanceKm,
                        routeBasis = if (actualOrigin == null) {
                            FlightRouteDistanceBasis.MISSING_AIRPORT_COORDINATES
                        } else {
                            FlightRouteDistanceBasis.DIVERTED_MISSING_ACTUAL_COORDINATES
                        },
                        effectiveMonth = segment.effectiveMonth
                    )
                }
            }

            FlightLifecycleStatus.COMPLETED,
            FlightLifecycleStatus.PLANNED,
            FlightLifecycleStatus.UNCONFIRMED -> EvaluatedFlightSegment(
                activityId = segment.activityId,
                status = segment.status,
                eligibility = eligibility,
                effectiveYear = segment.effectiveYear,
                distanceKm = scheduledDistanceKm,
                scheduledDistanceKm = scheduledDistanceKm,
                routeBasis = if (scheduledDistanceKm != null) {
                    FlightRouteDistanceBasis.SCHEDULED_ROUTE
                } else {
                    FlightRouteDistanceBasis.MISSING_AIRPORT_COORDINATES
                },
                effectiveMonth = segment.effectiveMonth
            )
        }
    }

    fun aggregate(
        segments: Iterable<FlightSegmentSnapshot>,
        referenceYear: Int,
        timeZoneId: String
    ): FlightStatisticsSummary {
        require(timeZoneId.isNotBlank()) { "Time zone ID must not be blank" }
        // Defensive deduplication by canonical activity ID prevents double-counting a segment.
        val uniqueEvaluated = segments.distinctBy { it.activityId }.map(::evaluateSegment)
        val referenceYearSegments = uniqueEvaluated.filter { it.effectiveYear == referenceYear }
        val currentYearStats = summarizePeriod(referenceYearSegments)
        val allTimeStats = summarizePeriod(uniqueEvaluated)
        val byMonth = referenceYearSegments.groupBy { it.effectiveMonth }
        val monthlyActivity = (1..12).map { month ->
            val monthStats = summarizePeriod(byMonth[month].orEmpty())
            MonthlyFlightActivity(
                month = month,
                completedFlightCount = monthStats.completedFlightCount,
                divertedFlightCount = monthStats.divertedFlightCount,
                plannedFlightCount = monthStats.plannedFlightCount,
                unconfirmedFlightCount = monthStats.unconfirmedFlightCount,
                cancelledFlightCount = monthStats.cancelledFlightCount,
                flownDistanceKm = monthStats.flownDistanceKm,
                flownSegmentsMissingCoordinates = monthStats.flownSegmentsMissingCoordinates
            )
        }
        val availableYears = (uniqueEvaluated.map { it.effectiveYear } + referenceYear)
            .distinct()
            .sortedDescending()
        return FlightStatisticsSummary(
            referenceYear = referenceYear,
            timeZoneId = timeZoneId,
            currentYear = currentYearStats,
            allTime = allTimeStats,
            methodology = FlightDistanceMethodology(),
            monthlyActivity = monthlyActivity,
            availableYears = availableYears
        )
    }

    private fun summarizePeriod(segments: List<EvaluatedFlightSegment>): FlightPeriodStatistics {
        var completedOnScheduled = 0
        var diverted = 0
        var planned = 0
        var unconfirmed = 0
        var cancelled = 0

        var flownDistanceKm = 0.0
        var plannedDistanceKm = 0.0
        var unconfirmedDistanceKm = 0.0

        var flownWithDistance = 0
        var flownMissingCoordinates = 0
        var plannedWithDistance = 0
        var plannedMissingCoordinates = 0
        var unconfirmedWithDistance = 0
        var unconfirmedMissingCoordinates = 0

        segments.forEach { segment ->
            when (segment.eligibility) {
                FlightDistanceEligibility.COUNTED_AS_FLOWN -> {
                    if (segment.status == FlightLifecycleStatus.DIVERTED) diverted++ else completedOnScheduled++
                    val distance = segment.distanceKm
                    if (distance != null) {
                        flownDistanceKm += distance
                        flownWithDistance++
                    } else {
                        flownMissingCoordinates++
                    }
                }

                FlightDistanceEligibility.PLANNED_NOT_FLOWN -> {
                    planned++
                    val distance = segment.distanceKm
                    if (distance != null) {
                        plannedDistanceKm += distance
                        plannedWithDistance++
                    } else {
                        plannedMissingCoordinates++
                    }
                }

                FlightDistanceEligibility.UNCONFIRMED_REVIEW_REQUIRED -> {
                    unconfirmed++
                    val distance = segment.distanceKm
                    if (distance != null) {
                        unconfirmedDistanceKm += distance
                        unconfirmedWithDistance++
                    } else {
                        unconfirmedMissingCoordinates++
                    }
                }

                FlightDistanceEligibility.EXCLUDED_CANCELLED -> {
                    cancelled++
                }
            }
        }

        return FlightPeriodStatistics(
            completedFlightCount = completedOnScheduled + diverted,
            completedOnScheduledRouteCount = completedOnScheduled,
            divertedFlightCount = diverted,
            plannedFlightCount = planned,
            unconfirmedFlightCount = unconfirmed,
            cancelledFlightCount = cancelled,
            flownDistanceKm = flownDistanceKm,
            plannedDistanceKm = plannedDistanceKm,
            unconfirmedDistanceKm = unconfirmedDistanceKm,
            flownSegmentsWithDistance = flownWithDistance,
            flownSegmentsMissingCoordinates = flownMissingCoordinates,
            plannedSegmentsWithDistance = plannedWithDistance,
            plannedSegmentsMissingCoordinates = plannedMissingCoordinates,
            unconfirmedSegmentsWithDistance = unconfirmedWithDistance,
            unconfirmedSegmentsMissingCoordinates = unconfirmedMissingCoordinates
        )
    }
}
