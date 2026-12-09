package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.TripStopFact
import org.springframework.stereotype.Service
import java.util.UUID

/** A user's touched facts (`O(U)`), loaded by indexed SQL; never the full `geo_entity` graph. */
data class UserFootprintFacts(
    val flights: List<FlightSegmentFact>,
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val transitThresholdMinutes: Int,
)

interface UserFootprintRepository {
    fun loadFacts(userId: UUID): UserFootprintFacts

    /** Nodes for [entityIds] plus their 1–2 hop ancestors (city, territorial units). */
    fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode>
}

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
            facts.flights, facts.stops, facts.visits, nodes, facts.transitThresholdMinutes
        )
    }
}
