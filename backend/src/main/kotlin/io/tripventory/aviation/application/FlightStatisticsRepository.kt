package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import java.time.Instant
import java.util.UUID

/**
 * Projection of a user's flight segment joined with canonical airport coordinates.
 *
 * Uses canonical `geo_entity_id` references rather than mutable IATA codes so closed or
 * historical airports remain resolvable even after their current IATA code is retired.
 */
data class FlightStatisticsRecord(
    val activityId: UUID,
    val status: FlightStatus,
    val scheduledDepartureAt: Instant,
    val actualDepartureAt: Instant?,
    val originAirportId: UUID,
    val originLatitude: Double?,
    val originLongitude: Double?,
    val scheduledDestinationAirportId: UUID,
    val scheduledDestinationLatitude: Double?,
    val scheduledDestinationLongitude: Double?,
    val actualDestinationAirportId: UUID?,
    val actualDestinationLatitude: Double?,
    val actualDestinationLongitude: Double?
)

fun interface FlightStatisticsRepository {
    fun findFlightSegmentsForStatistics(userId: UUID): List<FlightStatisticsRecord>
}
