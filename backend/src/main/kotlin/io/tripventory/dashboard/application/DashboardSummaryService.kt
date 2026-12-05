package io.tripventory.dashboard.application

import io.tripventory.aviation.application.FlightStatisticsService
import io.tripventory.countries.application.VisitedCountryCounter
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

data class DashboardSummary(
    val referenceYear: Int,
    val timeZoneId: String,
    val totalFlights: Int,
    val completedFlights: Int,
    val plannedFlights: Int,
    val unconfirmedFlights: Int,
    val cancelledFlights: Int,
    val airDistanceThisYearKm: Double,
    val airDistanceAllTimeKm: Double,
    val flightsMissingDistanceThisYear: Int,
    val flightsMissingDistance: Int,
    val partialAirDistance: Boolean,
    val visitedPlaces: Int,
    val visitedCountries: Int,
    val totalRoadTrips: Int,
    val completedRoadTrips: Int,
    val activeRecordings: Int,
    val gpsRecordedRoadDistanceKm: Double
)

/**
 * Composes user-scoped travel-history summary metrics from the canonical domain services
 * and bounded repository aggregates.
 *
 * Flight activity, air distance (current year vs. all time), visited places, and visited
 * countries are primary. Road-trip metrics are kept secondary and report GPS-recorded
 * track distance separately from air distance.
 */
@Service
class DashboardSummaryService(
    private val flightStatistics: FlightStatisticsService,
    private val visitedCountries: VisitedCountryCounter,
    private val repository: DashboardSummaryRepository
) {
    @Transactional(readOnly = true)
    fun summary(
        userId: UUID,
        requestedTimeZone: String? = null,
        requestedYear: Int? = null
    ): DashboardSummary {
        val flights = flightStatistics.summarize(
            userId = userId,
            requestedTimeZone = requestedTimeZone,
            requestedYear = requestedYear
        )
        val roadTrips = repository.findRoadTripSummary(userId)
        val visitedPlaces = repository.findVisitedPlaceCount(userId)
        val visitedCountryCount = visitedCountries.visitedCount(userId)

        return DashboardSummary(
            referenceYear = flights.referenceYear,
            timeZoneId = flights.timeZoneId,
            totalFlights = flights.allTime.totalRecordedFlights,
            completedFlights = flights.allTime.completedFlightCount,
            plannedFlights = flights.allTime.plannedFlightCount,
            unconfirmedFlights = flights.allTime.unconfirmedFlightCount,
            cancelledFlights = flights.allTime.cancelledFlightCount,
            airDistanceThisYearKm = flights.currentYear.flownDistanceKm,
            airDistanceAllTimeKm = flights.allTime.flownDistanceKm,
            flightsMissingDistanceThisYear = flights.currentYear.flownSegmentsMissingCoordinates,
            flightsMissingDistance = flights.allTime.flownSegmentsMissingCoordinates,
            partialAirDistance = flights.allTime.isPartialFlownDistance,
            visitedPlaces = visitedPlaces,
            visitedCountries = visitedCountryCount,
            totalRoadTrips = roadTrips.totalRoadTrips,
            completedRoadTrips = roadTrips.completedRoadTrips,
            activeRecordings = roadTrips.activeRecordings,
            gpsRecordedRoadDistanceKm = roadTrips.gpsRecordedRoadDistanceKm
        )
    }
}
