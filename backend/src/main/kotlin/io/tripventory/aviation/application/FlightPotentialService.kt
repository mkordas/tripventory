package io.tripventory.aviation.application

import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementFacts
import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.collections.application.SetState
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.footprint.AirportState
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.LandingOverride
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

enum class FlightPotentialAssumption { CALCULATED, TRANSIT_ASSUMED, STAY_ASSUMED, RECORDED_OVERRIDE }

data class FlightPotential(
    val flightId: UUID,
    val version: Long,
    val variants: List<FlightPotentialVariant>,
)

data class FlightPotentialVariant(
    val assumption: FlightPotentialAssumption,
    val countries: List<FlightPotentialCountry>,
    val airports: List<FlightPotentialAirport>,
    val setProgress: List<FlightPotentialSetProgress>,
    val trophyTiers: List<FlightPotentialTrophyTier>,
    val truncated: Boolean,
)

data class FlightPotentialCountry(val countryId: String, val beforeCounted: Boolean, val afterCounted: Boolean)

data class FlightPotentialAirport(val airportId: String, val beforeStates: Set<AirportState>, val afterStates: Set<AirportState>)

data class FlightPotentialSetProgress(
    val collectionId: UUID,
    val systemCode: String?,
    val editionToken: Long,
    val beforeCollected: Int,
    val afterCollected: Int,
    val total: Int?,
    val state: SetState,
)

data class FlightPotentialTrophyTier(
    val familyId: String,
    val tier: String,
    val beforeUnlocked: Boolean,
    val afterUnlocked: Boolean,
)

/**
 * Read-only evaluation of one saved planned flight (TV-337). The selected plan is replaced in memory by an
 * ephemeral flown segment; every unselected plan remains context-only and nothing is staged or persisted.
 */
@Service
class FlightPotentialService(
    private val flights: FlightActivityRepository,
    private val footprintRepository: UserFootprintRepository,
    private val collectionProgress: CollectionProgressReader,
    private val achievementManifest: AchievementManifest,
    private val achievementMembership: AchievementMembershipSource,
    private val flightAchievementFacts: FlightAchievementFacts,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun evaluate(userId: UUID, flightId: UUID): FlightPotential {
        val flight = flights.findByIdForUser(userId, flightId) ?: throw NotFoundException("Flight was not found")
        if (flight.status != FlightStatus.PLANNED) throw ConflictException("Only planned flights can be evaluated")

        val facts = footprintRepository.loadFacts(userId)
        val selected = facts.flights.singleOrNull { it.id == flightId.toString() }
            ?: error("Saved planned flight is missing from footprint facts")
        val actualAircraft = flightAchievementFacts.completedFlights(userId)
            .mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }
        val selectedAircraft = flight.candidate.aircraftTypeCode?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

        return evaluateScenario(
            userId = userId,
            facts = facts,
            selected = selected,
            actualAircraftTypeIds = actualAircraft,
            selectedAircraftTypeId = selectedAircraft,
            flightId = flightId,
            version = flight.rowVersion,
        )
    }

    internal fun evaluateScenario(
        userId: UUID,
        facts: UserFootprintFacts,
        selected: FlightSegmentFact,
        actualAircraftTypeIds: Set<String>,
        selectedAircraftTypeId: String?,
        flightId: UUID,
        version: Long,
    ): FlightPotential {
        val scenarioChoices = when {
            selected.landingOverride != null -> listOf(FlightPotentialAssumption.RECORDED_OVERRIDE to null as LandingOverride?)
            isLandingKnown(selected, facts.flights) -> listOf(FlightPotentialAssumption.CALCULATED to null)
            else -> listOf(
                FlightPotentialAssumption.TRANSIT_ASSUMED to LandingOverride.TRANSIT,
                FlightPotentialAssumption.STAY_ASSUMED to LandingOverride.COUNT,
            )
        }

        val touchedEntityIds = buildSet {
            collectTouched(facts, this)
            collectTouched(scenarioFacts(facts, setOf(selected.id)), this)
        }
        val nodes = if (touchedEntityIds.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touchedEntityIds)
        val beforeFootprint = FootprintPolicy.evaluate(
            facts.flights, facts.stops, facts.visits, nodes,
            facts.transitThresholdMinutes, facts.achievements,
        )

        val variants = scenarioChoices.map { (assumption, forcedOverride) ->
            val afterFacts = scenarioFacts(facts, setOf(selected.id), forcedOverride)
            val afterFootprint = FootprintPolicy.evaluate(
                afterFacts.flights, afterFacts.stops, afterFacts.visits, nodes,
                afterFacts.transitThresholdMinutes, afterFacts.achievements,
            )
            val countries = countryChanges(beforeFootprint, afterFootprint)
            val airports = airportChanges(beforeFootprint, afterFootprint)
            val sets = setProgressChanges(userId, beforeFootprint, afterFootprint)
            val trophies = trophyTierChanges(
                beforeFootprint,
                afterFootprint,
                actualAircraftTypeIds,
                if (selectedAircraftTypeId != null) actualAircraftTypeIds + selectedAircraftTypeId else actualAircraftTypeIds,
            )
            val truncated = countries.size > MAX_CHANGES || airports.size > MAX_CHANGES ||
                sets.size > MAX_CHANGES || trophies.size > MAX_CHANGES
            FlightPotentialVariant(
                assumption = assumption,
                countries = countries.take(MAX_CHANGES),
                airports = airports.take(MAX_CHANGES),
                setProgress = sets.take(MAX_CHANGES),
                trophyTiers = trophies.take(MAX_CHANGES),
                truncated = truncated,
            )
        }
        return FlightPotential(flightId, version, variants)
    }

    internal fun scenarioFacts(
        facts: UserFootprintFacts,
        selectedPlanIds: Set<String>,
        forcedLandingOverride: LandingOverride? = null,
    ): UserFootprintFacts {
        require(selectedPlanIds.size <= MAX_SELECTED_PLANS) { "At most $MAX_SELECTED_PLANS plans can be selected" }
        return facts.copy(
            flights = facts.flights.map { flight ->
                if (flight.id !in selectedPlanIds) flight else flight.copy(
                    contextOnly = false,
                    cancelled = false,
                    landingOverride = forcedLandingOverride ?: flight.landingOverride,
                )
            }
        )
    }

    private fun isLandingKnown(selected: FlightSegmentFact, candidates: List<FlightSegmentFact>): Boolean {
        val selectedArriveUtcMs = selected.arriveUtcMs
        if (selected.precision != FlightPrecision.TIMED || selectedArriveUtcMs == null) return false
        val onward = candidates
            .filter { candidate ->
                val departUtcMs = candidate.departUtcMs
                candidate.id != selected.id && !candidate.cancelled &&
                    (candidate.precision == FlightPrecision.TIMED || candidate.precision == FlightPrecision.DATE_ONLY) &&
                    candidate.departLocalDate >= selected.arriveLocalDate &&
                    (departUtcMs == null || departUtcMs >= selectedArriveUtcMs)
            }
            .minWithOrNull(compareBy({ it.departLocalDate }, { it.departUtcMs ?: Long.MAX_VALUE }, { it.id }))
            ?: return true
        if (onward.departureAirportId != selected.arrivalAirportId) return true
        if (onward.departLocalDate > selected.arriveLocalDate) return true
        return onward.departUtcMs != null
    }

    private fun countryChanges(before: FootprintResult, after: FootprintResult): List<FlightPotentialCountry> =
        (before.countedCountries + after.countedCountries)
            .filter { (it in before.countedCountries) != (it in after.countedCountries) }
            .sorted()
            .map { id -> FlightPotentialCountry(id, id in before.countedCountries, id in after.countedCountries) }

    private fun airportChanges(before: FootprintResult, after: FootprintResult): List<FlightPotentialAirport> =
        (before.airports.keys + after.airports.keys)
            .filter { id -> before.airports[id]?.states.orEmpty() != after.airports[id]?.states.orEmpty() }
            .sorted()
            .map { id ->
                FlightPotentialAirport(
                    id,
                    before.airports[id]?.states.orEmpty(),
                    after.airports[id]?.states.orEmpty(),
                )
            }

    private fun setProgressChanges(
        userId: UUID,
        beforeFootprint: FootprintResult,
        afterFootprint: FootprintResult,
    ): List<FlightPotentialSetProgress> {
        val beforeVisited = visitedIds(beforeFootprint)
        val afterVisited = visitedIds(afterFootprint)
        val changedVisited = (beforeVisited - afterVisited) + (afterVisited - beforeVisited)
        if (changedVisited.isEmpty()) return emptyList()

        val affectedSets = collectionProgress.progress(changedVisited, collectionIds = null)
        if (affectedSets.isEmpty()) return emptyList()
        val collectionIds = affectedSets.map { it.collectionId }
        val before = collectionProgress.progress(beforeVisited, collectionIds).associateBy { it.collectionId }
        val after = collectionProgress.progress(afterVisited, collectionIds).associateBy { it.collectionId }
        return affectedSets.map { set ->
            val beforeSet = before.getValue(set.collectionId)
            val afterSet = after.getValue(set.collectionId)
            FlightPotentialSetProgress(
                collectionId = set.collectionId,
                systemCode = set.systemCode,
                editionToken = set.editionToken ?: beforeSet.editionToken ?: afterSet.editionToken ?: 0,
                beforeCollected = beforeSet.collected ?: 0,
                afterCollected = afterSet.collected ?: 0,
                total = set.total,
                state = set.state,
            )
        }.sortedBy { it.collectionId }
    }

    private fun trophyTierChanges(
        beforeFootprint: FootprintResult,
        afterFootprint: FootprintResult,
        beforeAircraftTypeIds: Set<String>,
        afterAircraftTypeIds: Set<String>,
    ): List<FlightPotentialTrophyTier> {
        val beforeInputs = achievementInputs(beforeFootprint, beforeAircraftTypeIds)
        val afterInputs = achievementInputs(afterFootprint, afterAircraftTypeIds)
        if (beforeInputs == afterInputs) return emptyList()

        val beforeTiers = unlockedTiers(achievementMembership.resolve(beforeInputs))
        val afterTiers = unlockedTiers(achievementMembership.resolve(afterInputs))
        return (beforeTiers + afterTiers)
            .filter { (it in beforeTiers) != (it in afterTiers) }
            .sortedWith(compareBy({ it.first }, { it.second }))
            .map { (familyId, tier) ->
                FlightPotentialTrophyTier(
                    familyId = familyId,
                    tier = tier,
                    beforeUnlocked = (familyId to tier) in beforeTiers,
                    afterUnlocked = (familyId to tier) in afterTiers,
                )
            }
    }

    private fun achievementInputs(footprint: FootprintResult, aircraftTypeIds: Set<String>) = AchievementInputs(
        countryIds = footprint.countedCountries.mapTo(linkedSetOf(), UUID::fromString),
        airportIds = footprint.airports
            .filterValues { it.flownTakeoffs + it.qualifyingStayLandings + it.transitLandings > 0 }
            .keys.mapTo(linkedSetOf(), UUID::fromString),
        aircraftTypeIds = aircraftTypeIds,
        placeIds = footprint.places.keys.mapTo(linkedSetOf(), UUID::fromString),
    )

    private fun unlockedTiers(membership: io.tripventory.achievements.application.ResolvedMembership): Set<Pair<String, String>> =
        AchievementEvaluator.evaluate(achievementManifest, membership.collected)
            .flatMapTo(linkedSetOf()) { family -> family.unlocked.map { family.familyId to it.name } }

    private fun visitedIds(footprint: FootprintResult): Set<UUID> = buildSet {
        footprint.cities.keys.forEach { add(UUID.fromString(it)) }
        footprint.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
        footprint.places.keys.forEach { add(UUID.fromString(it)) }
        footprint.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
    }

    private fun collectTouched(facts: UserFootprintFacts, out: MutableSet<String>) {
        facts.flights.forEach {
            if (!it.contextOnly) {
                out.add(it.departureAirportId)
                out.add(it.arrivalAirportId)
            }
        }
        facts.stops.forEach {
            out.add(it.entityId)
            it.selectedTerritorialUnitId?.let(out::add)
        }
        facts.visits.forEach {
            out.add(it.entityId)
            out.addAll(it.allSelectedTerritorialUnitIds)
        }
    }

    companion object {
        const val MAX_SELECTED_PLANS = 8
        const val MAX_CHANGES = 100
    }
}
