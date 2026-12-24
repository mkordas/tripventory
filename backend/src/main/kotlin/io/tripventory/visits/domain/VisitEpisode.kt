package io.tripventory.visits.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

enum class VisitDatePrecision {
    EXACT_DAY,
    DATE_RANGE,
    MONTH,
    MONTH_RANGE,
    YEAR,
    YEAR_RANGE,
    SEASON,
    DECADE,
    APPROXIMATE,
    OPEN_ENDED,
    UNKNOWN
}

enum class VisitDateSemantics { POINT, DURATION, WINDOW, UNSPECIFIED }

enum class VisitSource {
    MANUAL_USER,
    CSV_IMPORT,
    ROAD_TRIP_CONFIRMATION,
    DERIVED_PROPAGATION,
    GPS_AUTOMATIC,
    TRAVEL_STORY
}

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
    val rowVersion: Long,
    val dateSemantics: VisitDateSemantics = defaultSemantics(precision),
    val timeMetaJson: String? = null,
    val provenanceKind: String = "MANUAL",
    val provenanceDetailJson: String? = null,
    val journeyId: UUID? = null,
    val orderRank: Int? = null,
) {
    companion object {
        fun defaultSemantics(precision: VisitDatePrecision): VisitDateSemantics = when (precision) {
            VisitDatePrecision.EXACT_DAY -> VisitDateSemantics.POINT
            VisitDatePrecision.DATE_RANGE -> VisitDateSemantics.DURATION
            VisitDatePrecision.UNKNOWN -> VisitDateSemantics.UNSPECIFIED
            else -> VisitDateSemantics.WINDOW
        }
    }
}

object VisitDateRange {
    fun normalize(precision: VisitDatePrecision, start: LocalDate?, end: LocalDate?): Pair<LocalDate?, LocalDate?> {
        if (precision == VisitDatePrecision.UNKNOWN) {
            require(start == null && end == null) { "UNKNOWN precision must not specify start or end dates" }
            return null to null
        }
        if (precision == VisitDatePrecision.OPEN_ENDED || precision == VisitDatePrecision.APPROXIMATE) {
            if (start != null && end != null) {
                require(!start.isAfter(end)) { "Visit start date must not be after end date" }
            }
            return start to end
        }
        val requiredStart = requireNotNull(start) { "$precision precision requires a start date" }
        val requiredEnd = requireNotNull(end) { "$precision precision requires an end date" }
        require(!requiredStart.isAfter(requiredEnd)) { "Visit start date must not be after end date" }
        return when (precision) {
            VisitDatePrecision.EXACT_DAY -> {
                require(requiredStart == requiredEnd) { "EXACT_DAY requires identical start and end dates" }
                requiredStart to requiredEnd
            }
            VisitDatePrecision.DATE_RANGE,
            VisitDatePrecision.MONTH_RANGE,
            VisitDatePrecision.YEAR_RANGE,
            VisitDatePrecision.SEASON,
            VisitDatePrecision.DECADE -> requiredStart to requiredEnd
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
            VisitDatePrecision.OPEN_ENDED,
            VisitDatePrecision.APPROXIMATE,
            VisitDatePrecision.UNKNOWN -> start to end
        }
    }
}
