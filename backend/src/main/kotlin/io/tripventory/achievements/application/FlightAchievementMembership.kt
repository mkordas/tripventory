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
    private val aircraftByIcao by lazy { aircraft.all().associateBy { it.icao.uppercase() } }
    private val airportEditions by lazy { AirportCollectorEditions.load() }
    private val collector by lazy { AviationCollectorMembership.fromCatalogue(aircraft.catalogueEntries()) }
    private val seatMembership by lazy { AircraftSeatMembership.load(aircraft.catalogueEntries().mapTo(hashSetOf()) { it.icao }) }

    /** The touched airports (eligible flown endpoints) and aircraft types of the user's completed flights. */
    fun load(userId: UUID): AchievementInputs {
        val facts = flights.completedFlights(userId)
        return AchievementInputs(
            completedFlightFacts = facts,
            airportIds = facts.flatMapTo(linkedSetOf()) { listOf(it.originAirportId, it.destinationAirportId) },
            aircraftTypeIds = facts.mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } },
        )
    }

    fun resolve(userId: UUID): ResolvedMembership = resolve(load(userId))

    fun resolve(inputs: AchievementInputs): ResolvedMembership {
        val airportIds = inputs.airportIds
        val typeCodes = inputs.aircraftTypeIds.mapTo(linkedSetOf()) { it.trim().uppercase() }.filterTo(linkedSetOf()) { it.isNotEmpty() }

        val rareOrBetter = linkedSetOf<String>()
        val vaulted = linkedSetOf<String>()
        val entities = mutableListOf<CanonicalTpEntity>()
        val airportRows = airports.airportsByIds(airportIds)
        if (airportIds.isNotEmpty()) {
            airportRows.forEach { airport ->
                val assessment = AirportSnapshotService.assess(airport)
                val tier = assessment.tier ?: return@forEach // gated out (general aviation) or unknown: not a collectible
                val id = airport.geoEntityId.toString()
                if (assessment.isVaulted) vaulted += id else if (tier >= RarityTier.RARE) rareOrBetter += id
                // A vaulted (closed) airport earns set progress but no entity TP until the owner decides it should (OD-06).
                if (!assessment.isVaulted) entities += CanonicalTpEntity(id, tier)
            }
        }

        val rareAircraft = linkedSetOf<String>()
        if (typeCodes.isNotEmpty()) {
            typeCodes.forEach { code ->
                val type = aircraftByIcao[code] ?: return@forEach // unknown type: never guessed (Tier E)
                val tier = AircraftRarity.of(type.produced, type.classic)?.tier ?: return@forEach
                if (tier >= RarityTier.RARE) rareAircraft += code
                entities += CanonicalTpEntity("aircraft:$code", tier)
            }
        }

        val aviation = collector.resolveWithCalendar(inputs)
        val collectorSets = aviation.collected + inputs.completedFlightFacts?.let { TravelPatternMembership.resolve(it) + seatMembership.resolve(it) }.orEmpty()
        val airportCodes = airportEditions.knownCodes(airportRows, collectorSets.getValue("FLOWN_AIRPORTS"))
        return ResolvedMembership(
            airportCodes = airportCodes,
            collected = mapOf(
                "AIRPORTS_RARE_OR_BETTER" to rareOrBetter,
                "AIRPORTS_VAULTED" to vaulted,
                "AIRCRAFT_RARE_OR_BETTER" to rareAircraft,
            ) + collectorSets + airportEditions.resolveCodes(airportCodes),
            tpEntities = entities,
            measuredCounts = collector.measuredCounts(inputs),
            monthlyFlights = aviation.monthlyFlights,
        )
    }

    fun checklists(resolved: ResolvedMembership) = airportEditions.checklists(resolved)

    fun resolvedSets(): Set<String> = RESOLVED + AviationCollectorMembership.SET_IDS + airportEditions.setIds + TravelPatternMembership.SET_IDS + AircraftSeatMembership.SET_IDS

    companion object {
        val RESOLVED = setOf("AIRPORTS_RARE_OR_BETTER", "AIRPORTS_VAULTED", "AIRCRAFT_RARE_OR_BETTER")
    }
}
