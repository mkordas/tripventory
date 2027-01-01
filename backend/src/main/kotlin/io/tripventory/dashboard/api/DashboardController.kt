package io.tripventory.dashboard.api

import io.tripventory.dashboard.application.DashboardSummaryService
import io.tripventory.dashboard.application.OverviewStats
import io.tripventory.dashboard.application.OverviewStatsService
import io.tripventory.identity.CurrentUserProvider
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Aggregated, account-scoped travel-history metrics for the application overview.
 *
 * Flight activity, air distance (current year and all time), visited places, and visited
 * countries are first-class. Road-trip metrics are deliberately grouped last and report
 * GPS-recorded distance only.
 */
@RestController
@RequestMapping("/api/v1/dashboard")
class DashboardController(
    private val summaryService: DashboardSummaryService,
    private val overviewStats: OverviewStatsService,
    private val currentUser: CurrentUserProvider
) {
    /** Strip under the Overview map: all time by default, one calendar year, or cumulative up to `through` (Era scrubber). */
    @GetMapping("/overview-stats")
    fun overviewStats(
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestParam(name = "year", required = false) year: Int?,
        @RequestParam(name = "through", required = false) through: Int?,
        @org.springframework.web.bind.annotation.RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?,
        @RequestParam(name = "from", required = false) from: String? = null,
        @RequestParam(name = "to", required = false) to: String? = null,
    ): OverviewStats = overviewStats.stats(currentUser.requireUserId(), timeZone, year, acceptLanguage, through, from = from, to = to)

    @GetMapping("/summary")
    fun summary(
        @RequestParam(name = "timeZone", required = false) timeZone: String?,
        @RequestParam(name = "year", required = false) year: Int?
    ): DashboardSummaryResponse {
        val summary = summaryService.summary(
            userId = currentUser.requireUserId(),
            requestedTimeZone = timeZone,
            requestedYear = year
        )
        return DashboardSummaryResponse(
            referenceYear = summary.referenceYear,
            timeZoneId = summary.timeZoneId,
            totalFlights = summary.totalFlights,
            completedFlights = summary.completedFlights,
            plannedFlights = summary.plannedFlights,
            unconfirmedFlights = summary.unconfirmedFlights,
            cancelledFlights = summary.cancelledFlights,
            airDistanceThisYearKm = summary.airDistanceThisYearKm,
            airDistanceAllTimeKm = summary.airDistanceAllTimeKm,
            flightsMissingDistanceThisYear = summary.flightsMissingDistanceThisYear,
            flightsMissingDistance = summary.flightsMissingDistance,
            partialAirDistance = summary.partialAirDistance,
            visitedPlaces = summary.visitedPlaces,
            visitedCountries = summary.visitedCountries,
            totalRoadTrips = summary.totalRoadTrips,
            completedRoadTrips = summary.completedRoadTrips,
            activeRecordings = summary.activeRecordings,
            gpsRecordedRoadDistanceKm = summary.gpsRecordedRoadDistanceKm
        )
    }
}

data class DashboardSummaryResponse(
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
