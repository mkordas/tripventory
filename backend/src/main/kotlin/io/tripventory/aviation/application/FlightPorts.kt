package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightActivity
import io.tripventory.aviation.domain.FlightCandidate
import io.tripventory.aviation.domain.FlightSearchCriteria
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityRelation
import java.util.UUID

interface FlightSearchProvider {
    val providerCode: String
    fun search(criteria: FlightSearchCriteria): List<FlightCandidate>
    fun resolve(candidateId: String): FlightCandidate?
}

interface FlightActivityRepository {
    fun lockUserTimeline(userId: UUID)
    fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity?
    /** True when the candidate id is taken, also by a soft-deleted flight (the unique key still covers it). */
    fun candidateIdUsed(userId: UUID, providerCode: String, candidateId: String): Boolean = false
    fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval>
    fun findRelationsForUser(userId: UUID): List<ActivityRelation>
    fun save(activity: FlightActivity): FlightActivity
    fun findAllForUser(userId: UUID): List<FlightActivity>
    fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity?
}
