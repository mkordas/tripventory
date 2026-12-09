package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class FlightSelectionService(
    private val flightSearch: FlightSearchService,
    private val repository: FlightActivityRepository
) {
    /**
     * User-row locking serializes all timeline writes for the same owner. The shared validator
     * is the deterministic rule source. Database constraints remain the final referential guard.
     */
    @Transactional
    fun select(userId: UUID, providerCode: String, candidateId: String): FlightActivity {
        repository.lockUserTimeline(userId)
        repository.findByProviderCandidate(userId, providerCode, candidateId)?.let { return it }

        val candidate = flightSearch.resolve(providerCode, candidateId)
        val activityId = UUID.randomUUID()
        val interval = ActivityInterval(
            id = ActivityId(activityId.toString()),
            userId = UserId(userId.toString()),
            kind = ActivityKind.FLIGHT,
            status = ActivityStatus.PLANNED,
            range = TemporalRange(candidate.scheduledDeparture.instant.toEpochMilli(), candidate.scheduledArrival.instant.toEpochMilli())
        )
        val conflicts = TimelineValidator.findUnexplainedOverlaps(
            candidate = interval,
            existing = repository.findActiveTimelineIntervals(userId),
            relations = repository.findRelationsForUser(userId)
        )
        if (conflicts.isNotEmpty()) {
            throw ConflictException(
                "This flight overlaps another activity in your timeline. Review the dates and times before adding it."
            )
        }

        return repository.save(
            FlightActivity(activityId, userId, candidate, FlightStatus.PLANNED, Instant.now())
        )
    }

    @Transactional(readOnly = true)
    fun list(userId: UUID): List<FlightActivity> = repository.findAllForUser(userId)

    /** Historical flights saved with dates only; they never appear in [list], which is timed flights. */
    @Transactional(readOnly = true)
    fun listDateOnly(userId: UUID) = repository.findDateOnlyForUser(userId)

    @Transactional(readOnly = true)
    fun get(userId: UUID, flightId: UUID): FlightActivity =
        repository.findByIdForUser(userId, flightId) ?: throw NotFoundException("Flight was not found")
}
