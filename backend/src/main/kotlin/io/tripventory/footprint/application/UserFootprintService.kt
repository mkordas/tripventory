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

interface UserFootprintRepository {
    fun loadFacts(userId: UUID): UserFootprintFacts

    /** Nodes for [entityIds] plus their 1–2 hop ancestors (city, territorial units). */
    fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode>

    /** Labels for trip stops and visits by fact id; [SourceLabel.refId] is the trip id for a stop, the visit id for a visit. */
    fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel>
}

data class SourceLabel(val refId: String, val label: String, val isTrip: Boolean)

/** One non-flight fact that makes a country count (flights keep their own landing explanation). */
data class CountrySource(val kind: BecauseKind, val factId: String, val occurredOn: LocalDate?)

/** Read-time footprint projection (`RV-01`): nothing derived here is ever written back as a visit. */
@Service
class UserFootprintService(private val repository: UserFootprintRepository) {
    fun footprint(userId: UUID): FootprintResult {
        val facts = repository.loadFacts(userId)
        val touched = buildSet {
            facts.flights.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
            facts.stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
            facts.visits.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
        }
        val nodes = if (touched.isEmpty()) emptyMap() else repository.loadNodes(userId, touched)
        return FootprintPolicy.evaluate(
            facts.flights, facts.stops, facts.visits, nodes, facts.transitThresholdMinutes, facts.achievements
        )
    }

    /**
     * Trips and visits (never flights, which the flight landing rule explains) behind each counted country, keyed by country id.
     * One entry per fact, so several stops of one trip in a country each count as a separate fact.
     */
    fun nonFlightSources(userId: UUID): Map<String, List<CountrySource>> {
        val result = footprint(userId)
        return result.countedCountries.associateWith { id ->
            result.territorialUnits[id].orEmpty().filter { it.kind != BecauseKind.STAY_LANDING }
                .distinctBy { it.sourceId }.map { CountrySource(it.kind, it.sourceId, it.occurredOn) }
        }.filterValues { it.isNotEmpty() }
    }

    fun labels(userId: UUID, sources: Collection<CountrySource>): Map<String, SourceLabel> =
        if (sources.isEmpty()) emptyMap() else repository.describeSources(userId, sources.map { it.factId }.toSet())
}
