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
    /** Providers with a shared airport response can override this to avoid duplicate paid calls. */
    fun searchBatch(criteria: List<FlightSearchCriteria>): List<FlightCandidate> {
        val failures = mutableListOf<Exception>()
        val found = criteria.flatMap {
            try { search(it) } catch (error: Exception) { failures += error; emptyList() }
        }
        if (found.isEmpty() && failures.size == criteria.size && failures.isNotEmpty()) throw failures.first()
        return found
    }
    fun resolve(candidateId: String): FlightCandidate?
    /** Every leg this flight number operates on [date] (local departure date). Providers without a number lookup return nothing. */
    fun searchByNumber(flightNumber: String, date: java.time.LocalDate): List<FlightCandidate> = emptyList()
}

interface FlightActivityRepository {
    fun lockUserTimeline(userId: UUID)
    fun findByProviderCandidate(userId: UUID, providerCode: String, candidateId: String): FlightActivity?
    /** True when the candidate id is taken, also by a soft-deleted flight (the unique key still covers it). */
    fun candidateIdUsed(userId: UUID, providerCode: String, candidateId: String): Boolean = false
    fun findActiveTimelineIntervals(userId: UUID): List<ActivityInterval>
    fun findRelationsForUser(userId: UUID): List<ActivityRelation>
    fun save(activity: FlightActivity): FlightActivity
    /** Saves with the exact airports the user's flight date resolved to (TV-223); [save] looks them up by today's IATA code instead. */
    fun saveWithAirports(activity: FlightActivity, originAirportId: UUID, destinationAirportId: UUID): FlightActivity = save(activity)
    fun findAllForUser(userId: UUID): List<FlightActivity>
    fun findByIdForUser(userId: UUID, flightId: UUID): FlightActivity?
    /** Physical scheduled endpoints, including for date-only flights. */
    fun scheduledAirportIds(userId: UUID, flightId: UUID): Pair<UUID, UUID>? = null
    /** Physical origin, scheduled destination and recorded diversion endpoint for a saved flight. */
    fun journeyAirportIds(userId: UUID, flightId: UUID): Triple<UUID, UUID, UUID?>? =
        scheduledAirportIds(userId, flightId)?.let { Triple(it.first, it.second, null) }

    /** The user's saved date-only flights, newest first (TV-277). */
    fun findDateOnlyForUser(userId: UUID): List<io.tripventory.aviation.domain.DateOnlyFlight> = emptyList()
    /** Targeted single date-only flight lookup for [userId]. */
    fun findDateOnlyByIdForUser(userId: UUID, flightId: UUID): io.tripventory.aviation.domain.DateOnlyFlight? =
        findDateOnlyForUser(userId).firstOrNull { it.id == flightId }
    /** A date-only flight stored under the same request id, if any (idempotent replay). */
    fun findDateOnlyByCandidate(userId: UUID, providerCode: String, candidateId: String): io.tripventory.aviation.domain.DateOnlyFlight? = null
    fun saveDateOnly(flight: io.tripventory.aviation.domain.DateOnlyFlight, originAirportId: UUID, destinationAirportId: UUID, providerCode: String, dataQualityLabel: String): io.tripventory.aviation.domain.DateOnlyFlight =
        throw UnsupportedOperationException("Date-only flights are not supported by this repository")
}
