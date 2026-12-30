package io.tripventory.roadtrips.application

import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.TripUniqueItemDto
import io.tripventory.shared.domain.footprint.TripUniqueContribution
import io.tripventory.shared.domain.footprint.TripUniqueItem
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Read-only unique atlas credit of one owned completed trip. Nothing is persisted. */
@Service
class TripUniqueContributionService(
    private val roadTrips: RoadTripRepository,
    private val footprint: UserFootprintRepository,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun evaluate(userId: UUID, tripId: UUID, languageTag: String): TripUniqueContributionDto {
        val trip = roadTrips.findTrip(userId, tripId) ?: throw NotFoundException("Road trip was not found")
        if (trip.status != "COMPLETED") {
            return TripUniqueContributionDto(tripId.toString())
        }
        val facts = footprint.loadFacts(userId)
        val touched = buildSet {
            facts.flights.filter { !it.contextOnly }.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
            facts.stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add); it.visitEntityId?.let(::add) }
            facts.visits.forEach { add(it.entityId); addAll(it.allSelectedTerritorialUnitIds) }
        }
        val nodes = if (touched.isEmpty()) emptyMap() else footprint.loadNodes(userId, touched)
        val result = TripUniqueContribution.evaluate(
            tripId.toString(), facts.flights, facts.stops, facts.visits, nodes,
            facts.transitThresholdMinutes, facts.achievements,
        )
        val stops = facts.stops.associate { it.id to it.entityId }
        val entityIds = buildSet {
            for (item in result.countries + result.cities) {
                add(item.entityId)
                add(stops.getValue(item.stopId))
            }
        }
        val names = if (entityIds.isEmpty()) emptyMap() else footprint.describeEntities(entityIds, languageTag)
        // The resolver is a batch lookup, not a total map by contract. A missing
        // catalogue name is an integrity failure, never a UUID or another stop's label.
        check(entityIds.all { id -> names[id]?.let { it.entityId == id && it.name.isNotBlank() } == true }) {
            "Unique trip credit catalogue descriptions are incomplete"
        }
        fun TripUniqueItem.toDto() = TripUniqueItemDto(
            entityId = entityId,
            name = names.getValue(entityId).name,
            stopId = stopId,
            stopName = names.getValue(stops.getValue(stopId)).name,
        )
        return TripUniqueContributionDto(
            tripId = tripId.toString(),
            countries = result.countries.map { it.toDto() },
            cities = result.cities.map { it.toDto() },
        )
    }
}
