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
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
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
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class FlightPotentialAssumption { CALCULATED, TRANSIT_ASSUMED, STAY_ASSUMED, RECORDED_OVERRIDE }

data class FlightPotential(
    val flightId: UUID,
    val version: Long,
    val variants: List<FlightPotentialVariant>,
    val briefing: FlightPotentialBriefing,
)

enum class FlightPotentialBriefingState { KNOWN, UNKNOWN, NOT_APPLICABLE, CONDITIONAL }

data class FlightPotentialBriefingValue<T>(val state: FlightPotentialBriefingState, val value: T? = null)

data class FlightPotentialBriefing(
    val loadedAt: Instant,
    val distanceKilometers: FlightPotentialBriefingValue<Double>,
    val distanceEarthSharePercent: FlightPotentialBriefingValue<Double>,
    val scheduledDurationMinutes: FlightPotentialBriefingValue<Long>,
    val clockChangeMinutes: FlightPotentialBriefingValue<Long>,
    val crossesEquator: FlightPotentialBriefingValue<Boolean>,
    val crossesDateLine: FlightPotentialBriefingValue<Boolean>,
    val destinationRarityTier: FlightPotentialBriefingValue<String>,
    val destinationAnnualPassengers: FlightPotentialBriefingValue<Long>,
    val destinationSpecialApproach: FlightPotentialBriefingValue<String>,
    val firstAircraftType: FlightPotentialBriefingValue<Boolean>,
    val firstCountry: FlightPotentialBriefingValue<Boolean>,
    val firstAirport: FlightPotentialBriefingValue<Boolean>,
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
 * Read-only evaluation of saved planned flights (TV-337/369). Each selected plan becomes an
 * ephemeral flown segment; every unselected plan remains context-only and nothing is staged or persisted.
 */
@Service
class FlightPotentialService(
    private val flights: FlightPotentialPlanReader,
    private val footprintRepository: UserFootprintRepository,
    private val collectionProgress: CollectionProgressReader,
    private val achievementManifest: AchievementManifest,
    private val achievementMembership: AchievementMembershipSource,
    private val flightAchievementFacts: FlightAchievementFacts,
    private val airportSnapshot: AirportSnapshotService,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun evaluate(userId: UUID, flightId: UUID): FlightPotential = evaluateSelection(userId, listOf(flightId))

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun evaluateSelection(
        userId: UUID,
        flightIds: List<UUID>,
        expectedVersions: Map<UUID, Long>? = null,
    ): FlightPotential {
        require(flightIds.size in 1..MAX_SELECTED_PLANS) { "Select one to eight flights" }
        val ids = flightIds.toSet()
        require(expectedVersions == null || expectedVersions.keys == ids) { "Expected a version for each flight" }
        val plans = flights.loadPlans(userId, ids).associateBy { it.id }
        if (plans.keys != ids) throw NotFoundException("Flight was not found")
        if (plans.values.any { it.status != FlightStatus.PLANNED ||
                (expectedVersions != null && expectedVersions[it.id] != it.version) }) {
            throw ConflictException("The selected plans are no longer current")
        }
        val facts = footprintRepository.loadFacts(userId)
        val byId = facts.flights.associateBy { it.id }
        val selected = ids.map { id ->
            byId[id.toString()]?.takeIf { it.contextOnly && !it.cancelled }
                ?: throw ConflictException("The selected plans are no longer current")
        }
        validatePotentialSelection(userId, selected)
        val actualAircraft = flightAchievementFacts.completedFlights(userId)
            .mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }
        return evaluateScenario(userId, facts, selected, actualAircraft, ids.map(plans::getValue))
    }

    internal fun evaluateScenario(
        userId: UUID,
        facts: UserFootprintFacts,
        selected: List<FlightSegmentFact>,
        actualAircraftTypeIds: Set<String>,
        plans: List<PotentialPlan>,
    ): FlightPotential {
        val selectedIds = selected.mapTo(linkedSetOf()) { it.id }
        val aircraft = plans.map { it.aircraftType?.trim()?.uppercase()?.ifEmpty { null } }
        val assumedIds = selected.filter { it.landingOverride == null && !isLandingKnown(it, facts.flights) }
            .mapTo(mutableSetOf()) { it.id }
        val scenarioChoices = when {
            assumedIds.isNotEmpty() -> listOf(
                FlightPotentialAssumption.TRANSIT_ASSUMED to LandingOverride.TRANSIT,
                FlightPotentialAssumption.STAY_ASSUMED to LandingOverride.COUNT,
            )
            selected.any { it.landingOverride != null } -> listOf(FlightPotentialAssumption.RECORDED_OVERRIDE to null)
            else -> listOf(FlightPotentialAssumption.CALCULATED to null)
        }

        val touchedEntityIds = buildSet {
            collectTouched(facts, this)
            collectTouched(scenarioFacts(facts, selectedIds), this)
        }
        val nodes = if (touchedEntityIds.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touchedEntityIds)
        val beforeFootprint = FootprintPolicy.evaluate(
            facts.flights, facts.stops, facts.visits, nodes,
            facts.transitThresholdMinutes, facts.achievements,
        )

        val evaluated = scenarioChoices.map { (assumption, forcedOverride) ->
            val afterFacts = scenarioFacts(facts, selectedIds, assumedIds, forcedOverride)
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
                actualAircraftTypeIds + aircraft.filterNotNull(),
            )
            val truncated = countries.size > MAX_CHANGES || airports.size > MAX_CHANGES ||
                sets.size > MAX_CHANGES || trophies.size > MAX_CHANGES
            EvaluatedScenario(
                assumption = assumption,
                afterFootprint = afterFootprint,
                countries = countries.take(MAX_CHANGES),
                airports = airports.take(MAX_CHANGES),
                setProgress = sets.take(MAX_CHANGES),
                trophyTiers = trophies.take(MAX_CHANGES),
                truncated = truncated,
            )
        }
        val variants = evaluated.map { scenario ->
            FlightPotentialVariant(
                assumption = scenario.assumption,
                countries = scenario.countries,
                airports = scenario.airports,
                setProgress = scenario.setProgress,
                trophyTiers = scenario.trophyTiers,
                truncated = scenario.truncated,
            )
        }
        return FlightPotential(
            flightId = plans.first().id,
            version = plans.first().version,
            variants = variants,
            briefing = buildBriefing(
                selected = selected.first(),
                beforeFootprint = beforeFootprint,
                afterFootprints = evaluated.map { it.afterFootprint },
                actualAircraftTypeIds = actualAircraftTypeIds,
                selectedAircraftTypeId = aircraft.first(),
            ),
        )
    }

    private data class EvaluatedScenario(
        val assumption: FlightPotentialAssumption,
        val afterFootprint: FootprintResult,
        val countries: List<FlightPotentialCountry>,
        val airports: List<FlightPotentialAirport>,
        val setProgress: List<FlightPotentialSetProgress>,
        val trophyTiers: List<FlightPotentialTrophyTier>,
        val truncated: Boolean,
    )

    private fun buildBriefing(
        selected: FlightSegmentFact,
        beforeFootprint: FootprintResult,
        afterFootprints: List<FootprintResult>,
        actualAircraftTypeIds: Set<String>,
        selectedAircraftTypeId: String?,
    ): FlightPotentialBriefing {
        val endpointIds = setOf(selected.departureAirportId, selected.arrivalAirportId)
            .map(UUID::fromString)
            .toSet()
        val endpoints = airportSnapshot.airportsByIds(endpointIds)
            .associateBy { it.geoEntityId.toString() }
        val origin = endpoints[selected.departureAirportId]
        val destination = endpoints[selected.arrivalAirportId]
        val distance = greatCircleKilometers(origin, destination)

        return FlightPotentialBriefing(
            loadedAt = Instant.now(),
            distanceKilometers = distance?.let(::knownValue) ?: unknownValue(),
            distanceEarthSharePercent = distance
                ?.let { knownValue(it / EARTH_CIRCUMFERENCE_KILOMETERS * 100.0) }
                ?: unknownValue(),
            scheduledDurationMinutes = scheduledDurationMinutes(selected),
            clockChangeMinutes = clockChangeMinutes(selected, origin, destination),
            crossesEquator = if (distance == null) unknownValue() else knownValue(crossesEquator(origin!!, destination!!)),
            crossesDateLine = if (distance == null) unknownValue() else knownValue(crossesDateLine(origin!!, destination!!)),
            destinationRarityTier = destination?.let { AirportSnapshotService.assess(it).tier?.name }
                ?.let(::knownValue) ?: unknownValue(),
            destinationAnnualPassengers = when (destination?.annualPassengers) {
                null -> unknownValue()
                else -> if (destination.annualPassengers < SMALL_AIRPORT_PASSENGERS) {
                    knownValue(destination.annualPassengers)
                } else {
                    notApplicableValue()
                }
            },
            destinationSpecialApproach = if (destination == null) unknownValue() else
                destination.specialApproachCode?.let(::knownValue) ?: notApplicableValue(),
            firstAircraftType = if (selectedAircraftTypeId == null) {
                unknownValue()
            } else {
                knownValue(selectedAircraftTypeId !in actualAircraftTypeIds)
            },
            firstCountry = firstCountryValue(destination, beforeFootprint, afterFootprints),
            firstAirport = knownValue(
                beforeFootprint.airports[selected.arrivalAirportId]?.states?.isNotEmpty() != true,
            ),
        )
    }

    private fun scenarioFacts(
        facts: UserFootprintFacts,
        selectedPlanIds: Set<String>,
        assumedIds: Set<String> = emptySet(),
        forcedLandingOverride: LandingOverride? = null,
    ): UserFootprintFacts {
        require(selectedPlanIds.size <= MAX_SELECTED_PLANS) { "At most $MAX_SELECTED_PLANS plans can be selected" }
        return facts.copy(
            flights = facts.flights.map { flight ->
                if (flight.id !in selectedPlanIds) flight else flight.copy(
                    contextOnly = false,
                    cancelled = false,
                    landingOverride = if (flight.id in assumedIds) forcedLandingOverride else flight.landingOverride,
                )
            }
        )
    }

    private fun greatCircleKilometers(origin: Airport?, destination: Airport?): Double? {
        val originLatitude = origin?.latitude ?: return null
        val originLongitude = origin?.longitude ?: return null
        val destinationLatitude = destination?.latitude ?: return null
        val destinationLongitude = destination?.longitude ?: return null
        val latitudeDelta = Math.toRadians(destinationLatitude - originLatitude)
        val longitudeDelta = Math.toRadians(destinationLongitude - originLongitude)
        val originLatitudeRadians = Math.toRadians(originLatitude)
        val destinationLatitudeRadians = Math.toRadians(destinationLatitude)
        val haversine = sin(latitudeDelta / 2).let { it * it } +
            cos(originLatitudeRadians) * cos(destinationLatitudeRadians) *
            sin(longitudeDelta / 2).let { it * it }
        val centralAngle = 2 * atan2(sqrt(haversine), sqrt(1 - haversine))
        return EARTH_RADIUS_KILOMETERS * centralAngle
    }

    private fun crossesEquator(origin: Airport, destination: Airport): Boolean {
        val originLatitude = origin.latitude ?: return false
        val destinationLatitude = destination.latitude ?: return false
        return originLatitude <= 0.0 && destinationLatitude >= 0.0 ||
            originLatitude >= 0.0 && destinationLatitude <= 0.0
    }

    private fun crossesDateLine(origin: Airport, destination: Airport): Boolean {
        val originLongitude = origin.longitude ?: return false
        val destinationLongitude = destination.longitude ?: return false
        return kotlin.math.abs(destinationLongitude - originLongitude) > 180.0
    }

    private fun scheduledDurationMinutes(selected: FlightSegmentFact): FlightPotentialBriefingValue<Long> {
        val departUtcMs = selected.departUtcMs ?: return unknownValue()
        val arriveUtcMs = selected.arriveUtcMs ?: return unknownValue()
        if (arriveUtcMs <= departUtcMs) return unknownValue()
        return knownValue((arriveUtcMs - departUtcMs) / MINUTES_PER_HOUR_MS)
    }

    private fun clockChangeMinutes(
        selected: FlightSegmentFact,
        origin: Airport?,
        destination: Airport?,
    ): FlightPotentialBriefingValue<Long> {
        if (selected.precision != FlightPrecision.TIMED) return notApplicableValue()
        val departUtcMs = selected.departUtcMs ?: return unknownValue()
        val arriveUtcMs = selected.arriveUtcMs ?: return unknownValue()
        val originZone = origin?.timeZoneId?.let(::zoneById) ?: return unknownValue()
        val destinationZone = destination?.timeZoneId?.let(::zoneById) ?: return unknownValue()
        val originOffset = originZone.rules.getOffset(Instant.ofEpochMilli(departUtcMs)).totalSeconds / SECONDS_PER_MINUTE
        val destinationOffset = destinationZone.rules.getOffset(Instant.ofEpochMilli(arriveUtcMs)).totalSeconds / SECONDS_PER_MINUTE
        return knownValue((destinationOffset - originOffset).toLong())
    }

    private fun zoneById(zoneId: String): ZoneId? = runCatching { ZoneId.of(zoneId) }.getOrNull()

    private fun firstCountryValue(
        destination: Airport?,
        beforeFootprint: FootprintResult,
        afterFootprints: List<FootprintResult>,
    ): FlightPotentialBriefingValue<Boolean> {
        val countryId = destination?.countryFlag?.geoEntityId?.toString() ?: return unknownValue()
        val before = countryId in beforeFootprint.countedCountries
        if (before) return knownValue(false)
        val after = afterFootprints.map { countryId in it.countedCountries }
        return when {
            after.all { it } -> knownValue(true)
            after.none { it } -> knownValue(false)
            else -> FlightPotentialBriefingValue(FlightPotentialBriefingState.CONDITIONAL, true)
        }
    }

    private fun <T> knownValue(value: T) = FlightPotentialBriefingValue(FlightPotentialBriefingState.KNOWN, value)
    private fun <T> unknownValue() = FlightPotentialBriefingValue<T>(FlightPotentialBriefingState.UNKNOWN)
    private fun <T> notApplicableValue() = FlightPotentialBriefingValue<T>(FlightPotentialBriefingState.NOT_APPLICABLE)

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
        private const val EARTH_RADIUS_KILOMETERS = 6_371.0
        private const val EARTH_CIRCUMFERENCE_KILOMETERS = 2 * PI * EARTH_RADIUS_KILOMETERS
        private const val SMALL_AIRPORT_PASSENGERS = 1_000_000L
        private const val MINUTES_PER_HOUR_MS = 60_000L
        private const val SECONDS_PER_MINUTE = 60
    }
}
