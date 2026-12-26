package io.tripventory.intelligence.application

import io.tripventory.aviation.application.FlightActivityRepository
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.intelligence.infrastructure.jdbc.JdbcStagedProposalRepository
import io.tripventory.roadtrips.application.RoadTripClock
import io.tripventory.roadtrips.application.RoadTripRules
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.NameMatchVerdict
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import io.tripventory.visits.domain.VisitDateRange
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.temporal.ChronoUnit
import java.util.UUID

/** Staging accepts only structured details and never writes an activity. */
@Service
class ProposalVerificationService(
    private val proposals: JdbcStagedProposalRepository,
    private val timeline: FlightActivityRepository,
    private val timelineLock: UserTimelineLock
) {
    @Transactional
    fun stage(
        userId: UUID,
        details: ProposalDetails,
        source: ProposalSource,
        confidence: Double? = null,
        passengerNameVerdict: NameMatchVerdict? = null
    ): ProposalReview {
        require(confidence == null || confidence in 0.0..1.0) { "Proposal confidence must be between zero and one" }
        val interval = timedRange(details)
        requireCanonicalEntities(details)
        val proposal = proposals.insert(userId, details, source, confidence, passengerNameVerdict)
        val existing = if (interval == null) emptyList() else timeline.findActiveTimelineIntervals(userId)
        return ProposalReview(proposal, overlaps(userId, proposal, interval, existing))
    }

    @Transactional(readOnly = true)
    fun listForReview(userId: UUID): List<ProposalReview> {
        val rows = proposals.list(userId).map { it to timedRange(it.details) }
        val existing = if (rows.any { (_, interval) -> interval != null }) timeline.findActiveTimelineIntervals(userId) else emptyList()
        return rows.map { (proposal, interval) -> ProposalReview(proposal, overlaps(userId, proposal, interval, existing)) }
    }

    @Transactional
    fun dismiss(userId: UUID, id: UUID) {
        proposals.delete(userId, id)
    }

    /**
     * Called only from the user's confirmation flow. Use a normal activity command in the caller's
     * transaction after taking the proposal. A failed save rolls back consumption and releases the lock.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    fun takeForConfirmation(userId: UUID, id: UUID, passengerNameConfirmation: PassengerNameConfirmation? = null): StagedProposal {
        timelineLock.lock(userId)
        val proposal = proposals.lock(userId, id) ?: throw NotFoundException("Proposal was not found")
        val needsPassengerAnswer = proposal.source == ProposalSource.BOOKING || proposal.details is FlightProposal
        val passengerAccepted = when (passengerNameConfirmation) {
            PassengerNameConfirmation.MATCHES -> true
            PassengerNameConfirmation.DOES_NOT_MATCH -> false
            null -> proposal.bookingPassengerNameVerdict == NameMatchVerdict.MATCH
        }
        if (needsPassengerAnswer && !passengerAccepted) {
            throw ConflictException("Confirm that the passenger name matches yours before adding this proposal")
        }

        requireCanonicalEntities(proposal.details)
        val interval = timedRange(proposal.details)
        if (interval != null && overlaps(userId, proposal, interval, timeline.findActiveTimelineIntervals(userId)).isNotEmpty()) {
            throw ConflictException("This proposal overlaps an activity in your timeline. Review the dates and times before adding it.")
        }

        proposals.delete(userId, id)
        return proposal
    }

    private fun requireCanonicalEntities(details: ProposalDetails) {
        val ids = when (details) {
            is FlightProposal -> details.placeIds().toSet()
            is TripProposal -> details.cityIds.toSet()
            is VisitProposal -> setOf(details.geoEntityId)
        }
        val types = proposals.canonicalEntityTypes(ids)
        require(types.size == ids.size) { "Each proposal place must match a canonical catalogue entity" }
        when (details) {
            is FlightProposal -> {
                val airports = listOfNotNull(details.originAirportId, details.destinationAirportId)
                val countries = listOfNotNull(details.originCountryId, details.destinationCountryId)
                require(airports.distinct().size == airports.size && airports.all { types[it] == "AIRPORT" } &&
                    countries.all { types[it] == "TERRITORIAL_UNIT" }) {
                    "Flight proposals require distinct canonical airports or a country awaiting selection"
                }
            }
            is TripProposal -> require(types.values.all { it == "CITY" }) {
                "Trip stops must match canonical cities"
            }
            is VisitProposal -> Unit
        }
    }

    private fun timedRange(details: ProposalDetails): TemporalRange? = when (details) {
        is FlightProposal -> flightRange(details)
        is TripProposal -> {
            RoadTripRules.validateHistorical(null, details.startsOn, details.endsOn, details.cityIds, null)
            RoadTripClock.resolve(details.startsOn, details.endsOn, details.startTime, details.endTime, details.timeZone?.id)?.range
        }
        is VisitProposal -> {
            VisitDateRange.normalize(details.precision, details.startsOn, details.endsOn)
            null
        }
    }

    private fun flightRange(flight: FlightProposal): TemporalRange? {
        require(flight.flightNumber == null || FLIGHT_NUMBER.matches(flight.flightNumber)) {
            "Use a valid flight number or leave it unknown"
        }
        val departure = flight.departure
        val arrival = flight.arrival
        if (departure == null && arrival == null) {
            require(ChronoUnit.DAYS.between(flight.departureDate, flight.arrivalDate) in 0..1) { "Check the proposed flight dates" }
            return null
        }
        require(departure != null && arrival != null) { "Provide both flight times or use dates only" }
        require(departure.localDateTime.toLocalDate() == flight.departureDate && arrival.localDateTime.toLocalDate() == flight.arrivalDate) {
            "The proposed flight dates must match the local times"
        }
        return TemporalRange(departure.instant.toEpochMilli(), arrival.instant.toEpochMilli())
    }

    private fun overlaps(
        userId: UUID,
        proposal: StagedProposal,
        range: TemporalRange?,
        existing: List<ActivityInterval>
    ): List<UUID> {
        if (range == null) return emptyList()
        val kind = when (val details = proposal.details) {
            is FlightProposal -> ActivityKind.FLIGHT
            is TripProposal -> details.travelMode.activityKind
            is VisitProposal -> ActivityKind.VISIT
        }
        val candidate = ActivityInterval(ActivityId(proposal.id.toString()), UserId(userId.toString()), kind, ActivityStatus.PLANNED, range)
        // A staged proposal has no activity or persisted timeline relations.
        return TimelineValidator.findUnexplainedOverlaps(candidate, existing, emptyList())
            .map { UUID.fromString(it.conflicting.id.value) }
            .sorted()
    }

    companion object {
        private val FLIGHT_NUMBER = Regex("[A-Z0-9]{2,3}\\d{1,4}[A-Z]?")
    }
}
