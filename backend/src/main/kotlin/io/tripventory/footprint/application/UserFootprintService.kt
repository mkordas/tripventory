package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.TripStopFact
import org.springframework.stereotype.Service
import kotlinx.datetime.LocalDate
import java.util.UUID

/** A user's touched facts (`O(U)`), loaded by indexed SQL; never the full `geo_entity` graph. */
data class UserFootprintFacts(
    val flights: List<FlightSegmentFact>,
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val transitThresholdMinutes: Int,
    val achievements: List<AchievementVisitFact> = emptyList(),
)

data class NonFlightFootprintFacts(
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val touchedAirportIds: Set<String>,
)

interface UserFootprintRepository {
    fun loadFacts(userId: UUID): UserFootprintFacts
    fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?): NonFlightFootprintFacts

    /** Nodes for [entityIds] plus their 1–2 hop ancestors (city, territorial units). */
    fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode>

    /** Labels for trip stops and visits by fact id; [SourceLabel.refId] is the trip id for a stop, the visit id for a visit. */
    fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel>
}

data class FootprintProjection(val facts: UserFootprintFacts, val result: FootprintResult)

data class SourceLabel(val refId: String, val label: String, val isTrip: Boolean)

/** One non-flight fact that makes a country count (flights keep their own landing explanation). */
data class CountrySource(val kind: BecauseKind, val factId: String, val occurredOn: LocalDate?)

/** Read-time footprint projection (`RV-01`): nothing derived here is ever written back as a visit. */
@Service
class UserFootprintService(private val repository: UserFootprintRepository) {
    fun footprint(userId: UUID): FootprintResult = project(userId, presenceOnly = false)

    /** Sets use presence alone, so repeated facts at the same place need a single provenance path. */
    fun visitedEntityIds(userId: UUID): Set<UUID> {
        val result = project(userId, presenceOnly = true)
        return buildSet {
            result.cities.keys.forEach { add(UUID.fromString(it)) }
            result.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
            result.places.keys.forEach { add(UUID.fromString(it)) }
            result.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
        }
    }

    /** The loaded facts with their full (not presence-only) projection, for readers that need both (`TV-390`). */
    fun projection(userId: UUID): FootprintProjection {
        val facts = repository.loadFacts(userId)
        return FootprintProjection(facts, evaluate(userId, facts, presenceOnly = false))
    }

    private fun project(userId: UUID, presenceOnly: Boolean): FootprintResult =
        evaluate(userId, repository.loadFacts(userId), presenceOnly)

    private fun evaluate(userId: UUID, facts: UserFootprintFacts, presenceOnly: Boolean): FootprintResult {
        val stops = if (presenceOnly) facts.stops.distinctBy { it.entityId to it.selectedTerritorialUnitId } else facts.stops
        val visits = if (presenceOnly) facts.visits.distinctBy { it.entityId to it.allSelectedTerritorialUnitIds } else facts.visits
        val achievements = if (presenceOnly) facts.achievements.distinctBy { it.parentAttractionId } else facts.achievements
        val airports = buildSet {
            facts.flights.filter { !it.contextOnly }.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
        }
        val nodes = nodes(userId, stops, visits, airports)
        return FootprintPolicy.evaluate(
            facts.flights, stops, visits, nodes, facts.transitThresholdMinutes, achievements
        )
    }

    private fun nodes(userId: UUID, stops: List<TripStopFact>, visits: List<DirectVisitFact>, airports: Set<String>): Map<String, GeoNode> {
        val touched = buildSet {
            addAll(airports)
            stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
            visits.forEach { add(it.entityId); addAll(it.allSelectedTerritorialUnitIds) }
        }
        return if (touched.isEmpty()) emptyMap() else repository.loadNodes(userId, touched)
    }

    /**
     * Trips and visits (never flights, which the flight landing rule explains) behind each counted country, keyed by country id.
     * One entry per fact, so several stops of one trip in a country each count as a separate fact.
     */
    fun nonFlightSources(userId: UUID): Map<String, List<CountrySource>> {
        val facts = repository.loadNonFlightFacts(userId, airportIds = null)
        // Keep all the same graph roots so the ancestors available to these facts match the full projection.
        val nodes = nodes(userId, facts.stops, facts.visits, facts.touchedAirportIds)
        val result = FootprintPolicy.evaluate(emptyList(), facts.stops, facts.visits, nodes)
        return result.countedCountries.associateWith { id ->
            result.territorialUnits.getValue(id)
                .distinctBy { it.sourceId }.map { CountrySource(it.kind, it.sourceId, it.occurredOn) }
        }
    }

    /** Overview only needs which dates contributed. Resolve each distinct place and country-side selection once. */
    fun nonFlightCountryDates(userId: UUID, airportIds: Set<String>): Map<String, List<LocalDate?>> {
        val facts = repository.loadNonFlightFacts(userId, airportIds)
        val datesBySource = mutableMapOf<String, List<Pair<String, LocalDate?>>>()
        val stops = facts.stops.groupBy { it.entityId to it.selectedTerritorialUnitId }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "stop:$index")
            datesBySource[representative.id] = group.map { it.id to it.occurredOn }
            representative
        }
        val visits = facts.visits.groupBy { it.entityId to it.allSelectedTerritorialUnitIds }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "visit:$index")
            datesBySource[representative.id] = group.map { it.id to it.occurredOn }
            representative
        }
        val nodes = nodes(userId, stops, visits, airportIds)
        val result = FootprintPolicy.evaluate(emptyList(), stops, visits, nodes)
        return result.countedCountries.associateWith { country ->
            val seen = mutableSetOf<String>()
            buildList {
                result.territorialUnits.getValue(country).forEach { because ->
                    datesBySource.getValue(because.sourceId).forEach { (factId, date) ->
                        if (seen.add(factId)) add(date)
                    }
                }
            }
        }
    }

    fun labels(userId: UUID, sources: Collection<CountrySource>): Map<String, SourceLabel> =
        if (sources.isEmpty()) emptyMap() else repository.describeSources(userId, sources.map { it.factId }.toSet())
}
