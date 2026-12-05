package io.tripventory.dashboard.application

import java.util.UUID

data class DashboardRoadTripSummary(
    val totalRoadTrips: Int,
    val completedRoadTrips: Int,
    val activeRecordings: Int,
    val gpsRecordedRoadDistanceKm: Double
)

interface DashboardSummaryRepository {
    fun findRoadTripSummary(userId: UUID): DashboardRoadTripSummary
    fun findVisitedPlaceCount(userId: UUID): Int
}
