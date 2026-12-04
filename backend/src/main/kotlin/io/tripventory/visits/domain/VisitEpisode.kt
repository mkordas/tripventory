package io.tripventory.visits.domain

import java.time.LocalDate
import java.time.YearMonth
import java.util.UUID

enum class VisitDatePrecision { EXACT_DAY, DATE_RANGE, MONTH, YEAR }
enum class VisitSource { MANUAL_USER, CSV_IMPORT, ROAD_TRIP_CONFIRMATION, DERIVED_PROPAGATION }

data class VisitEpisode(
    val id: UUID,
    val activityId: UUID,
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate,
    val endsOn: LocalDate,
    val stayGroupId: UUID?,
    val parentEpisodeId: UUID?,
    val source: VisitSource,
    val notes: String?,
    val rowVersion: Long
)

object VisitDateRange {
    fun normalize(precision: VisitDatePrecision, start: LocalDate, end: LocalDate): Pair<LocalDate, LocalDate> {
        require(!start.isAfter(end)) { "Visit start date must not be after end date" }
        return when (precision) {
            VisitDatePrecision.EXACT_DAY -> {
                require(start == end) { "EXACT_DAY requires identical start and end dates" }
                start to end
            }
            VisitDatePrecision.DATE_RANGE -> start to end
            VisitDatePrecision.MONTH -> {
                require(start.year == end.year && start.month == end.month) { "MONTH precision must stay within one calendar month" }
                val month = YearMonth.from(start)
                require(start == month.atDay(1) && end == month.atEndOfMonth()) {
                    "MONTH precision must cover the complete calendar month"
                }
                start to end
            }
            VisitDatePrecision.YEAR -> {
                require(start.year == end.year) { "YEAR precision must stay within one calendar year" }
                require(start == LocalDate.of(start.year, 1, 1) && end == LocalDate.of(start.year, 12, 31)) {
                    "YEAR precision must cover the complete calendar year"
                }
                start to end
            }
        }
    }
}
