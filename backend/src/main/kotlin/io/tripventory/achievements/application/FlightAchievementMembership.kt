package io.tripventory.achievements.application

import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.shared.domain.AircraftRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import org.springframework.stereotype.Component
import java.util.UUID

/** Airport and aircraft membership derived from completed flights (read time, nothing stored, `RV-01`). */
@Component
class FlightAchievementMembership(
    private val flights: FlightAchievementFacts,
    private val airports: AirportSnapshotService,
    private val aircraft: AircraftTypeService,
) {
    private class Resolved(val sets: Map<String, Set<String>>, val entities: List<CanonicalTpEntity>)

    fun collectedBySet(userId: UUID): Map<String, Set<String>> = resolve(userId).sets

    fun tpEntities(userId: UUID): List<CanonicalTpEntity> = resolve(userId).entities

    private fun resolve(userId: UUID): Resolved {
        val facts = flights.completedFlights(userId)
        val airportIds = facts.flatMapTo(linkedSetOf()) { listOf(it.originAirportId, it.destinationAirportId) }
        val typeCodes = facts.mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }

        val rareOrBetter = linkedSetOf<String>()
        val vaulted = linkedSetOf<String>()
        val entities = mutableListOf<CanonicalTpEntity>()
        if (airportIds.isNotEmpty()) {
            airports.snapshot().airports.asSequence().filter { it.geoEntityId in airportIds }.forEach { airport ->
                val assessment = AirportSnapshotService.assess(airport)
                val tier = assessment.tier ?: return@forEach // gated out (general aviation) or unknown: not a collectible
                val id = airport.geoEntityId.toString()
                if (assessment.isVaulted) vaulted += id else if (tier >= RarityTier.RARE) rareOrBetter += id
                entities += CanonicalTpEntity(id, tier)
            }
        }

        val rareAircraft = linkedSetOf<String>()
        if (typeCodes.isNotEmpty()) {
            val byIcao = aircraft.all().associateBy { it.icao.uppercase() }
            typeCodes.forEach { code ->
                val type = byIcao[code] ?: return@forEach // unknown type: never guessed (Tier E)
                val tier = AircraftRarity.of(type.produced, type.classic)?.tier ?: return@forEach
                if (tier >= RarityTier.RARE) rareAircraft += code
                entities += CanonicalTpEntity("aircraft:$code", tier)
            }
        }

        return Resolved(
            sets = mapOf(
                "AIRPORTS_RARE_OR_BETTER" to rareOrBetter,
                "AIRPORTS_VAULTED" to vaulted,
                "AIRCRAFT_RARE_OR_BETTER" to rareAircraft,
            ),
            entities = entities,
        )
    }

    fun resolvedSets(): Set<String> = RESOLVED

    companion object {
        val RESOLVED = setOf("AIRPORTS_RARE_OR_BETTER", "AIRPORTS_VAULTED", "AIRCRAFT_RARE_OR_BETTER")
    }
}
