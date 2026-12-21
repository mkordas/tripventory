package io.tripventory.visits.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

enum class VisitDatePrecision { EXACT_DAY, DATE_RANGE, MONTH, YEAR, UNKNOWN }
enum class VisitSource { MANUAL_USER, CSV_IMPORT, ROAD_TRIP_CONFIRMATION, DERIVED_PROPAGATION, GPS_AUTOMATIC }

enum class GpsAutoVisitTrigger { FOREGROUND, GEOFENCE, TRIP_RECORDING }

/** Coordinate-free device receipt stored server-side (EXPLORE_ARCHITECTURE Commit). */
data class GpsAutomaticReceipt(
    val profileVersion: String,
    val consentEpochId: UUID,
    val consentEpochRevision: Long,
    val firstFixAt: java.time.Instant,
    val lastFixAt: java.time.Instant,
    val localDate: java.time.LocalDate,
    val zoneId: String,
    val independentFixCount: Int,
    val worstAccuracyM: Double,
    val trigger: GpsAutoVisitTrigger,
    val detectionId: UUID,
    val deviceCreatedAt: java.time.Instant,
)

data class VisitEpisode(
    val id: UUID,
    val activityId: UUID,
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val stayGroupId: UUID?,
    val parentEpisodeId: UUID?,
    val source: VisitSource,
    val notes: String?,
    val rowVersion: Long
)

object VisitDateRange {
    fun normalize(precision: VisitDatePrecision, start: LocalDate?, end: LocalDate?): Pair<LocalDate?, LocalDate?> {
        if (precision == VisitDatePrecision.UNKNOWN) {
            require(start == null && end == null) { "UNKNOWN precision must not specify start or end dates" }
            return null to null
        }
        val requiredStart = requireNotNull(start) { "$precision precision requires a start date" }
        val requiredEnd = requireNotNull(end) { "$precision precision requires an end date" }
        require(!requiredStart.isAfter(requiredEnd)) { "Visit start date must not be after end date" }
        return when (precision) {
            VisitDatePrecision.EXACT_DAY -> {
                require(requiredStart == requiredEnd) { "EXACT_DAY requires identical start and end dates" }
                requiredStart to requiredEnd
            }
            VisitDatePrecision.DATE_RANGE -> requiredStart to requiredEnd
            VisitDatePrecision.MONTH -> {
                require(requiredStart.year == requiredEnd.year && requiredStart.month == requiredEnd.month) { "MONTH precision must stay within one calendar month" }
                val month = YearMonth.from(requiredStart)
                require(requiredStart == month.atDay(1) && requiredEnd == month.atEndOfMonth()) {
                    "MONTH precision must cover the complete calendar month"
                }
                requiredStart to requiredEnd
            }
            VisitDatePrecision.YEAR -> {
                require(requiredStart.year == requiredEnd.year) { "YEAR precision must stay within one calendar year" }
                require(requiredStart == LocalDate.of(requiredStart.year, 1, 1) && requiredEnd == LocalDate.of(requiredStart.year, 12, 31)) {
                    "YEAR precision must cover the complete calendar year"
                }
                requiredStart to requiredEnd
            }
            VisitDatePrecision.UNKNOWN -> null to null
        }
    }
}
