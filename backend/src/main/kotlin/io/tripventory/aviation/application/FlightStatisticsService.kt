package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.shared.domain.FlightLifecycleStatus
import io.tripventory.shared.domain.FlightSegmentSnapshot
import io.tripventory.shared.domain.FlightStatisticsAggregator
import io.tripventory.shared.domain.FlightStatisticsSummary
import io.tripventory.shared.domain.GeoCoordinate
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.DateTimeException
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * User-scoped flight distance and activity statistics service.
 *
 * Timezone policy:
 * - Current-year aggregation uses the caller's requested IANA time zone (defaulting to `UTC`).
 * - Each segment is attributed to the calendar year of its effective departure instant
 *   (`actualDepartureAt ?: scheduledDepartureAt`) converted into that IANA time zone.
 * - All distance calculation and lifecycle eligibility rules live in the shared
 *   [FlightStatisticsAggregator] so backend and multiplatform clients agree on one policy.
 */
@Service
class FlightStatisticsService(
    private val repository: FlightStatisticsRepository,
    private val clock: Clock = Clock.systemUTC()
) {
    fun summarize(
        userId: UUID,
        requestedTimeZone: String? = null,
        requestedYear: Int? = null
    ): FlightStatisticsSummary {
        val zone = resolveTimeZone(requestedTimeZone)
        val normalizedZoneId = if (zone == ZoneOffset.UTC || zone.id == "Z") "UTC" else zone.id
        val referenceYear = resolveReferenceYear(requestedYear, zone)

        val snapshots = repository.findFlightSegmentsForStatistics(userId).map { record ->
            val effectiveDeparture = record.actualDepartureAt ?: record.scheduledDepartureAt
            val effectiveZoned = effectiveDeparture.atZone(zone)
            FlightSegmentSnapshot(
                activityId = record.activityId.toString(),
                status = record.status.toLifecycleStatus(),
                effectiveYear = effectiveZoned.year,
                originAirportId = record.originAirportId.toString(),
                originCoordinates = GeoCoordinate.fromNullable(record.originLatitude, record.originLongitude),
                scheduledDestinationAirportId = record.scheduledDestinationAirportId.toString(),
                scheduledDestinationCoordinates = GeoCoordinate.fromNullable(
                    record.scheduledDestinationLatitude,
                    record.scheduledDestinationLongitude
                ),
                actualDestinationAirportId = record.actualDestinationAirportId?.toString(),
                actualDestinationCoordinates = GeoCoordinate.fromNullable(
                    record.actualDestinationLatitude,
                    record.actualDestinationLongitude
                ),
                effectiveMonth = effectiveZoned.monthValue
            )
        }

        return FlightStatisticsAggregator.aggregate(
            segments = snapshots,
            referenceYear = referenceYear,
            timeZoneId = normalizedZoneId
        )
    }

    private fun resolveTimeZone(requestedTimeZone: String?): ZoneId {
        val trimmed = requestedTimeZone?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try {
            ZoneId.of(trimmed)
        } catch (_: DateTimeException) {
            throw IllegalArgumentException("Unsupported IANA time zone: $trimmed")
        }
    }

    private fun resolveReferenceYear(requestedYear: Int?, zone: ZoneId): Int {
        if (requestedYear == null) {
            return LocalDate.now(clock.withZone(zone)).year
        }
        require(requestedYear in 1900..2200) { "Year must be between 1900 and 2200" }
        return requestedYear
    }

    private fun FlightStatus.toLifecycleStatus(): FlightLifecycleStatus = when (this) {
        FlightStatus.PLANNED -> FlightLifecycleStatus.PLANNED
        FlightStatus.COMPLETED -> FlightLifecycleStatus.COMPLETED
        FlightStatus.CANCELLED -> FlightLifecycleStatus.CANCELLED
        FlightStatus.DIVERTED -> FlightLifecycleStatus.DIVERTED
        FlightStatus.UNCONFIRMED -> FlightLifecycleStatus.UNCONFIRMED
    }
}
