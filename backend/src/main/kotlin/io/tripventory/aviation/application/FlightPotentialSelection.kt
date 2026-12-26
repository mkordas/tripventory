package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.ConflictException
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import java.util.UUID

data class PotentialPlan(val id: UUID, val status: FlightStatus, val version: Long, val aircraftType: String?)

fun interface FlightPotentialPlanReader {
    fun loadPlans(userId: UUID, ids: Set<UUID>): List<PotentialPlan>
}

/** Only compare the chosen legs. Actual history and unselected context are never alternatives. */
internal fun validatePotentialSelection(userId: UUID, selected: List<FlightSegmentFact>) {
    val intervals = mutableListOf<ActivityInterval>()
    selected.forEachIndexed { index, flight ->
        val start = flight.departUtcMs
        val end = flight.arriveUtcMs
        // Without a clock, the most precise shared slot is an exact day at the same origin.
        val sameSlot = selected.take(index).any { other ->
            if (start != null && other.departUtcMs != null) start == other.departUtcMs
            else flight.precision in exactDay && other.precision in exactDay &&
                flight.departureAirportId == other.departureAirportId && flight.departLocalDate == other.departLocalDate
        }
        if (sameSlot) throw ConflictException("Selected flights share a departure slot")
        if (start != null && end != null) {
            val interval = ActivityInterval(
                ActivityId(flight.id), UserId(userId.toString()), ActivityKind.FLIGHT,
                ActivityStatus.PLANNED, TemporalRange(start, end),
            )
            if (TimelineValidator.findUnexplainedOverlaps(interval, intervals, emptyList()).isNotEmpty()) {
                throw ConflictException("Selected flights overlap")
            }
            intervals.add(interval)
        }
    }
}

private val exactDay = setOf(FlightPrecision.TIMED, FlightPrecision.DATE_ONLY)
