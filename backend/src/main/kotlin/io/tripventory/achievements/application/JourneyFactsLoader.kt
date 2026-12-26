package io.tripventory.achievements.application

import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.journey.JourneyAircraft
import io.tripventory.shared.domain.journey.JourneyAirportRecord
import io.tripventory.shared.domain.journey.JourneyFacts
import io.tripventory.shared.domain.journey.JourneyFactsAssembler
import io.tripventory.shared.domain.journey.JourneyFactsInputs
import io.tripventory.shared.domain.journey.JourneyFlightDetail
import io.tripventory.shared.domain.journey.JourneyPlace
import io.tripventory.shared.domain.journey.JourneyTripRow
import io.tripventory.shared.domain.journey.JourneyPeriod
import io.tripventory.shared.domain.wrapped.WrappedRange
import org.springframework.stereotype.Service
import java.util.UUID

/** Bounded, user-scoped reads behind [JourneyFactsLoader]: each call touches only this user's rows or the ids it is given. */
interface JourneyFactsRepository {
    /** Zones, offsets and aircraft type of the user's completed/diverted flights, keyed by segment id. */
    fun flightDetails(userId: UUID): Map<String, JourneyFlightDetail>
    fun airports(airportIds: Set<String>): Map<String, JourneyAirportRecord>

    /** The airport that holds each IATA code today. */
    fun currentCodeHolders(codes: Set<String>): Map<String, String>
    fun aircraft(icaoCodes: Set<String>): Map<String, JourneyAircraft>
    fun places(entityIds: Set<String>): Map<String, JourneyPlace>

    /** One row per non-transit stop of every completed, non-deleted road trip (a stop-less trip yields one row without a stop). */
    fun completedTrips(userId: UUID): List<JourneyTripRow>
}

/**
 * Loads the user's [JourneyFacts] (`TV-390`) in one bounded `O(U)` pass: the footprint facts and projection already used
 * everywhere (so presence can never disagree with the footprint), then a fixed number of id-bounded detail reads.
 * Read-only; never evaluates trophies, never writes.
 */
@Service
class JourneyFactsLoader(
    private val footprint: UserFootprintService,
    private val repository: JourneyFactsRepository,
) {
    fun load(userId: UUID): JourneyFacts = JourneyFactsAssembler.assemble(inputs(userId))

    fun loadPeriod(userId: UUID, range: WrappedRange?): JourneyPeriod = JourneyPeriod.select(inputs(userId), range)

    private fun inputs(userId: UUID): JourneyFactsInputs {
        val projection = footprint.projection(userId)
        val facts = projection.facts
        val result = projection.result
        val flights: List<FlightSegmentFact> = facts.flights.filter { !it.contextOnly }
        val details = repository.flightDetails(userId)
        val airportIds = flights.flatMapTo(HashSet()) { listOf(it.departureAirportId, it.arrivalAirportId) }
        val airports = repository.airports(airportIds)
        val aircraftCodes = flights.mapNotNullTo(HashSet()) { details[it.id]?.aircraftIcao }
        val placeIds = HashSet<String>().also { ids ->
            result.countedCountries.forEach { country ->
                result.territorialUnits[country].orEmpty().forEach { ids += it.path.first() }
            }
        }
        val currentCodes = airports.values.flatMapTo(HashSet()) { a -> listOfNotNull(a.currentIata) + a.lineage.map { it.code } }
        return JourneyFactsInputs(
            flights = facts.flights,
            flightDetails = details,
            airports = airports,
            codeHolders = repository.currentCodeHolders(currentCodes.map { it.uppercase() }.toSet()),
            aircraft = repository.aircraft(aircraftCodes),
            places = repository.places(placeIds),
            stops = facts.stops,
            visits = facts.visits,
            footprint = result,
            trips = repository.completedTrips(userId),
        )
    }
}
