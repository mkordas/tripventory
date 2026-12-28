package io.tripventory.roadtrips.application

import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.TripUniqueItemDto
import io.tripventory.shared.domain.footprint.TripUniqueContribution
import io.tripventory.shared.domain.footprint.TripUniqueItem
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** Read-only unique atlas credit of one owned completed trip. Nothing is persisted. */
@Service
class TripUniqueContributionService(
    private val roadTrips: RoadTripRepository,
    private val footprint: UserFootprintRepository,
    private val jdbc: JdbcTemplate,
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
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val names = names(result.countries + result.cities, facts.stops.associate { it.id to it.entityId }, language)
        return TripUniqueContributionDto(
            tripId = tripId.toString(),
            countries = result.countries.map { it.toDto(names) },
            cities = result.cities.map { it.toDto(names) },
        )
    }

    private fun TripUniqueItem.toDto(names: Map<String, String>) = TripUniqueItemDto(
        entityId = entityId,
        name = names[entityId] ?: entityId,
        stopId = stopId,
        stopName = names[stopId] ?: names[entityId] ?: entityId,
    )

    private fun names(
        items: List<TripUniqueItem>,
        stopCities: Map<String, String>,
        language: LanguagePreferences,
    ): Map<String, String> {
        if (items.isEmpty()) return emptyMap()
        val ids = linkedSetOf<UUID>()
        items.forEach { item ->
            runCatching { UUID.fromString(item.entityId) }.getOrNull()?.let(ids::add)
            stopCities[item.stopId]?.let { cityId -> runCatching { UUID.fromString(cityId) }.getOrNull()?.let(ids::add) }
        }
        if (ids.isEmpty()) return emptyMap()
        val entityNames = HashMap<String, String>()
        jdbc.query(
            """SELECT e.id, COALESCE(local_name.name, e.canonical_name) AS name
                 FROM geo_entity e
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) local_name ON TRUE
                WHERE e.id = ANY(?::uuid[])""".trimIndent(),
            { rs, _ -> entityNames[rs.getObject("id", UUID::class.java).toString()] = rs.getString("name") },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, ids.toTypedArray(),
        )
        val stopNames = items.associate { item ->
            item.stopId to (stopCities[item.stopId]?.let { entityNames[it] } ?: entityNames[item.entityId] ?: item.entityId)
        }
        return entityNames + stopNames
    }
}
