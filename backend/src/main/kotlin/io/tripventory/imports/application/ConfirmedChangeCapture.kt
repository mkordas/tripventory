package io.tripventory.imports.application

import io.tripventory.achievements.application.CompletedFlightFact
import io.tripventory.achievements.application.countryPresenceYears
import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementFacts
import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.collections.application.SetProgress
import io.tripventory.collections.application.SetState
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.domain.reveal.ConfirmedChangeDiff
import io.tripventory.shared.domain.reveal.ResolvedCollectibles
import io.tripventory.shared.domain.reveal.UnlockedTrophyTier
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/**
 * Only the facts made newly eligible by the current writer operation (`T` in the confirmed-change contract).
 * Flights whose ID already exists in the baseline (e.g. a PLANNED flight confirmed as COMPLETED/DIVERTED)
 * replace their prior entry in `F + T`.
 */
data class ConfirmedChangeDelta(
    val addedFlights: List<FlightSegmentFact> = emptyList(),
    val addedStops: List<TripStopFact> = emptyList(),
    val addedVisits: List<DirectVisitFact> = emptyList(),
    val addedAchievements: List<AchievementVisitFact> = emptyList(),
    val addedAircraftTypeCodes: Set<String> = emptySet(),
) {
    val isEmpty: Boolean
        get() = addedFlights.isEmpty() &&
            addedStops.isEmpty() &&
            addedVisits.isEmpty() &&
            addedAchievements.isEmpty() &&
            addedAircraftTypeCodes.isEmpty()
}

/** Row/item transition counts for the current writer operation alone. */
data class ConfirmedChangeCounts(
    val accepted: Int = 0,
    val skipped: Int = 0,
    val duplicate: Int = 0,
    val pending: Int = 0,
)

/** Pre-mutation facts `F` loaded once inside the writer's transaction after `lockUserTimeline`. */
class ConfirmedChangeBaseline internal constructor(
    internal val facts: UserFootprintFacts,
    internal val aircraftTypeIds: Set<String>?,
)

/**
 * Transactional confirmed-change capture (`TV-331`; reused by `TV-339`, `TV-356`, `TV-370`).
 *
 * Runs inside the writer's transaction after `lockUserTimeline`: loads facts `F` once, evaluates `F` and `F + T`
 * under one catalogue, rules and lens, and diffs countries, airports, collection completions (`TV-327`) and
 * trophy tiers (`TV-330`) via [ConfirmedChangeDiff]. Capture errors are isolated in a savepoint so the
 * enclosing commit still succeeds with [DiscoveryAttribution.UNAVAILABLE].
 */
@Service
class ConfirmedChangeCapture(
    private val footprintRepository: UserFootprintRepository,
    private val collectionProgress: CollectionProgressReader,
    private val achievementManifest: AchievementManifest,
    private val achievementMembership: AchievementMembershipSource,
    private val flightAchievementFacts: FlightAchievementFacts,
    private val transactionManager: PlatformTransactionManager? = null,
) {
    private val logger = LoggerFactory.getLogger(ConfirmedChangeCapture::class.java)

    /**
     * Loads the user's pre-mutation facts `F` once. Call only after acquiring `lockUserTimeline(userId)`.
     * Returns `null` if loading fails so the caller can still commit and report `UNAVAILABLE`.
     */
    fun loadBaseline(userId: UUID, includeAircraft: Boolean = false): ConfirmedChangeBaseline? =
        runIsolated {
            val facts = footprintRepository.loadFacts(userId)
            val aircraft = if (includeAircraft) loadAircraftTypeIds(userId) else null
            ConfirmedChangeBaseline(facts, aircraft)
        }.onFailure { error ->
            logger.warn("Confirmed-change baseline load failed for user={}: {}", userId, error.javaClass.simpleName)
        }.getOrNull()

    /**
     * Evaluates `F` and `F + T` under one edition and returns a bounded [ConfirmedChangeDto].
     * When [delta] is empty, skips all DB work and returns zero discoveries with [DiscoveryAttribution.AVAILABLE].
     * When [baseline] is null or evaluation fails, returns [ConfirmedChangeDiff.unavailable] without aborting the commit.
     */
    fun capture(
        userId: UUID,
        baseline: ConfirmedChangeBaseline?,
        delta: ConfirmedChangeDelta,
        counts: ConfirmedChangeCounts,
    ): ConfirmedChangeDto {
        if (delta.isEmpty) {
            return ConfirmedChangeDto(
                accepted = counts.accepted,
                skipped = counts.skipped,
                duplicate = counts.duplicate,
                pending = counts.pending,
                discoveries = emptyList(),
                totalDiscoveries = 0,
                attribution = DiscoveryAttribution.AVAILABLE,
            )
        }
        if (baseline == null) {
            return unavailable(counts)
        }
        return runIsolated {
            evaluateDiff(userId, baseline, delta, counts)
        }.onFailure { error ->
            logger.warn("Confirmed-change capture failed for user={}: {}", userId, error.javaClass.simpleName)
        }.getOrElse { unavailable(counts) }
    }

    private fun evaluateDiff(
        userId: UUID,
        baseline: ConfirmedChangeBaseline,
        delta: ConfirmedChangeDelta,
        counts: ConfirmedChangeCounts,
    ): ConfirmedChangeDto {
        val beforeFacts = baseline.facts
        val addedFlightIds = delta.addedFlights.mapTo(hashSetOf()) { it.id }
        val afterFacts = beforeFacts.copy(
            flights = beforeFacts.flights.filter { it.id !in addedFlightIds } + delta.addedFlights,
            stops = beforeFacts.stops + delta.addedStops,
            visits = beforeFacts.visits + delta.addedVisits,
            achievements = beforeFacts.achievements + delta.addedAchievements,
        )

        val touchedEntityIds = buildSet {
            collectTouched(beforeFacts, this)
            collectTouched(afterFacts, this)
        }
        val nodes = if (touchedEntityIds.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touchedEntityIds)

        val beforeFootprint = FootprintPolicy.evaluate(
            beforeFacts.flights, beforeFacts.stops, beforeFacts.visits, nodes,
            beforeFacts.transitThresholdMinutes, beforeFacts.achievements,
        )
        val afterFootprint = FootprintPolicy.evaluate(
            afterFacts.flights, afterFacts.stops, afterFacts.visits, nodes,
            afterFacts.transitThresholdMinutes, afterFacts.achievements,
        )

        val (beforeCompletedSets, afterCompletedSets) = diffCompletedSets(beforeFootprint, afterFootprint)
        val (beforeTrophies, afterTrophies) = diffTrophyTiers(userId, baseline, delta, beforeFootprint, afterFootprint)

        val before = ResolvedCollectibles(
            entityIds = entityIds(beforeFootprint),
            completedSetIds = beforeCompletedSets,
            unlockedTrophyTiers = beforeTrophies,
            eligibleItemCount = eligibleFactCount(beforeFacts),
        )
        val after = ResolvedCollectibles(
            entityIds = entityIds(afterFootprint),
            completedSetIds = afterCompletedSets,
            unlockedTrophyTiers = afterTrophies,
            eligibleItemCount = eligibleFactCount(afterFacts),
        )
        return ConfirmedChangeDiff.diff(
            before = before,
            after = after,
            accepted = counts.accepted,
            skipped = counts.skipped,
            duplicate = counts.duplicate,
            pending = counts.pending,
        )
    }

    /** Revalidate only current, owned facts, never infer presence from a previous reveal or an arbitrary trophy UUID. */
    @org.springframework.transaction.annotation.Transactional(readOnly = true,
        isolation = org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
    fun revalidate(userId: UUID, keys: List<String>): io.tripventory.shared.api.ConfirmedChangeReviewDto {
        require(keys.size <= ConfirmedChangeDiff.MAX_DISCOVERIES && keys.all { it.length <= 200 })
        val parsed = keys.distinct().associateWith { key ->
            val parts = key.split(':')
            val kind = parts.firstOrNull()?.let { name ->
                io.tripventory.shared.api.DiscoveryKind.entries.firstOrNull { it.name == name }
            }
            val ref = parts.getOrNull(1)
            val tier = parts.getOrNull(2)
            if (kind == null || ref.isNullOrBlank() || parts.size !in 2..3 ||
                (kind == io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER) != (tier != null)) null
            else io.tripventory.shared.api.DiscoveryDto(key, kind, ref, tier)
        }
        val facts = footprintRepository.loadFacts(userId)
        val touched = linkedSetOf<String>().also { collectTouched(facts, it) }
        val nodes = if (touched.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touched)
        val footprint = FootprintPolicy.evaluate(facts.flights, facts.stops, facts.visits, nodes,
            facts.transitThresholdMinutes, facts.achievements)
        val entities = entityIds(footprint)
        val setIds = parsed.values.filterNotNull().filter { it.kind == io.tripventory.shared.api.DiscoveryKind.SET_COMPLETED }
            .mapNotNull { runCatching { UUID.fromString(it.refId) }.getOrNull() }.distinct()
        val sets = if (setIds.isEmpty()) emptyMap() else collectionProgress.progress(visitedIds(footprint), setIds)
            .associateBy { it.collectionId.toString() }
        val trophiesRequested = parsed.values.any { it?.kind == io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER }
        val membership = if (trophiesRequested) {
            val events = flightAchievementFacts.completedFlights(userId)
            val aircraft = events.mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }
            achievementMembership.resolve(achievementInputs(footprint, aircraft, events))
        } else null
        val progress = membership?.let { AchievementEvaluator.evaluate(achievementManifest, it.collected, it.measuredCounts) }
            .orEmpty().associateBy { it.familyId }
        val resolved = membership?.let { it.resolvedSets ?: achievementMembership.resolvedSets() }.orEmpty()
        val present = io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT
        val absent = io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT
        val unknown = io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN
        fun status(value: Boolean) = if (value) present else absent
        return io.tripventory.shared.api.ConfirmedChangeReviewDto(parsed.mapValues { (_, item) ->
            when (item?.kind) {
                io.tripventory.shared.api.DiscoveryKind.FIRST_ITEM ->
                    if (item.refId == ConfirmedChangeDiff.FIRST_STAMP_REF_ID) status(eligibleFactCount(facts) > 0) else unknown
                io.tripventory.shared.api.DiscoveryKind.NEW_ENTITY ->
                    if (runCatching { UUID.fromString(item.refId).toString() == item.refId }.getOrDefault(false))
                        status(item.refId in entities) else unknown
                io.tripventory.shared.api.DiscoveryKind.SET_COMPLETED -> {
                    val result = sets[item.refId]
                    if (result == null || result.state == SetState.UNAVAILABLE) unknown else status(result.isCompleted())
                }
                io.tripventory.shared.api.DiscoveryKind.TROPHY_TIER -> {
                    val family = progress[item.refId]
                    val tier = io.tripventory.shared.domain.RarityTier.entries.firstOrNull { it.name == item.tier }
                    if (family == null || family.setId !in resolved || tier == null) unknown
                    else status(tier in family.unlocked)
                }
                null -> unknown
            }
        })
    }

    internal fun diffCompletedSets(
        beforeFootprint: FootprintResult,
        afterFootprint: FootprintResult,
    ): Pair<Set<String>, Set<String>> {
        val beforeVisited = visitedIds(beforeFootprint)
        val afterVisited = visitedIds(afterFootprint)
        if (afterVisited == beforeVisited || afterVisited.isEmpty()) return emptySet<String>() to emptySet()

        val afterProgress = collectionProgress.progress(afterVisited, collectionIds = null)
        val afterCompleted = afterProgress.filter { it.isCompleted() }
        if (afterCompleted.isEmpty()) return emptySet<String>() to emptySet()

        val beforeProgress = if (beforeVisited.isEmpty()) {
            collectionProgress.progress(emptySet(), afterCompleted.map { it.collectionId })
        } else {
            collectionProgress.progress(beforeVisited, afterCompleted.map { it.collectionId })
        }.associateBy { it.collectionId }

        for (set in afterCompleted) {
            val prior = beforeProgress[set.collectionId]
            if (prior == null || prior.editionToken != set.editionToken) {
                throw IllegalStateException("System set edition changed during confirmed-change capture")
            }
        }
        val beforeCompletedIds = beforeProgress.values
            .filter { it.isCompleted() }
            .mapTo(linkedSetOf()) { it.collectionId.toString() }
        val afterCompletedIds = afterCompleted.mapTo(linkedSetOf()) { it.collectionId.toString() }
        return beforeCompletedIds to afterCompletedIds
    }

    private fun diffTrophyTiers(
        userId: UUID,
        baseline: ConfirmedChangeBaseline,
        delta: ConfirmedChangeDelta,
        beforeFootprint: FootprintResult,
        afterFootprint: FootprintResult,
    ): Pair<Set<UnlockedTrophyTier>, Set<UnlockedTrophyTier>> {
        val addedAircraft = delta.addedAircraftTypeCodes
            .map { it.trim().uppercase() }
            .filterTo(linkedSetOf()) { it.isNotEmpty() }
        val beforeAircraft = when {
            baseline.aircraftTypeIds != null -> baseline.aircraftTypeIds
            addedAircraft.isNotEmpty() -> loadAircraftTypeIds(userId)
            else -> emptySet()
        }
        val afterAircraft = if (addedAircraft.isEmpty()) beforeAircraft else beforeAircraft + addedAircraft

        val changedIds = delta.addedFlights.mapTo(hashSetOf()) { it.id }
        val currentEvents = if (changedIds.isEmpty()) null else flightAchievementFacts.completedFlights(userId)
        val beforeInputs = achievementInputs(beforeFootprint, beforeAircraft, currentEvents?.filter { it.segmentId !in changedIds })
        val afterInputs = achievementInputs(afterFootprint, afterAircraft, currentEvents)
        if (beforeInputs == afterInputs) return emptySet<UnlockedTrophyTier>() to emptySet()

        val beforeMembership = achievementMembership.resolve(beforeInputs)
        val afterMembership = achievementMembership.resolve(afterInputs)
        val beforeProgress = AchievementEvaluator.evaluate(achievementManifest, beforeMembership.collected, beforeMembership.measuredCounts)
        val afterProgress = AchievementEvaluator.evaluate(achievementManifest, afterMembership.collected, afterMembership.measuredCounts)

        return unlockedTiers(beforeProgress) to unlockedTiers(afterProgress)
    }

    private fun loadAircraftTypeIds(userId: UUID): Set<String> =
        flightAchievementFacts.completedFlights(userId)
            .mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }

    private fun achievementInputs(footprint: FootprintResult, aircraftTypeIds: Set<String>, events: List<CompletedFlightFact>?) = AchievementInputs(
        completedFlightFacts = events,
        countryPresenceYears = footprint.countryPresenceYears(),
        footprint = footprint,
        countryIds = footprint.countedCountries.mapTo(linkedSetOf(), UUID::fromString),
        // Flown endpoints only (as the cabinet): ground-visit-only airports are not flight achievements.
        airportIds = footprint.airports
            .filterValues { it.flownTakeoffs + it.qualifyingStayLandings + it.transitLandings > 0 }
            .keys.mapTo(linkedSetOf(), UUID::fromString),
        aircraftTypeIds = aircraftTypeIds,
        placeIds = footprint.places.keys.mapTo(linkedSetOf(), UUID::fromString),
    )

    private fun unlockedTiers(
        progress: List<io.tripventory.shared.domain.achievements.FamilyProgress>,
    ): Set<UnlockedTrophyTier> = progress.flatMapTo(linkedSetOf()) { family ->
        family.unlocked.map { tier -> UnlockedTrophyTier(refId = family.familyId, tier = tier.name) }
    }

    private fun entityIds(footprint: FootprintResult): Set<String> = buildSet {
        addAll(footprint.countedCountries)
        footprint.airports.values.filter { it.states.isNotEmpty() }.forEach { add(it.airportId) }
        addAll(footprint.cities.keys)
        addAll(footprint.places.keys)
    }

    private fun visitedIds(footprint: FootprintResult): Set<UUID> = buildSet {
        footprint.cities.keys.forEach { add(UUID.fromString(it)) }
        footprint.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
        footprint.places.keys.forEach { add(UUID.fromString(it)) }
        footprint.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
    }

    private fun collectTouched(facts: UserFootprintFacts, out: MutableSet<String>) {
        facts.flights.filter { !it.contextOnly }.forEach {
            out.add(it.departureAirportId)
            out.add(it.arrivalAirportId)
        }
        facts.stops.forEach {
            out.add(it.entityId)
            it.selectedTerritorialUnitId?.let(out::add)
        }
        facts.visits.forEach {
            out.add(it.entityId)
            out.addAll(it.allSelectedTerritorialUnitIds)
        }
        facts.achievements.forEach { out.add(it.parentAttractionId) }
    }

    private fun eligibleFactCount(facts: UserFootprintFacts): Int =
        facts.flights.count { !it.contextOnly && !it.cancelled } +
            facts.stops.size +
            facts.visits.size +
            facts.achievements.size

    private fun SetProgress.isCompleted(): Boolean =
        state == SetState.AVAILABLE && (total ?: 0) > 0 && (collected ?: 0) >= (total ?: 0)

    private fun unavailable(counts: ConfirmedChangeCounts): ConfirmedChangeDto =
        ConfirmedChangeDiff.unavailable(
            accepted = counts.accepted,
            skipped = counts.skipped,
            duplicate = counts.duplicate,
            pending = counts.pending,
        )

    /** Isolates capture SQL errors in a JDBC savepoint so a failed capture never aborts the outer commit. */
    private fun <T> runIsolated(block: () -> T): Result<T> = runCatching {
        val txManager = transactionManager
        if (txManager == null) {
            block()
        } else {
            val template = TransactionTemplate(txManager).apply {
                propagationBehavior = TransactionDefinition.PROPAGATION_NESTED
            }
            @Suppress("UNCHECKED_CAST")
            template.execute { block() } as T
        }
    }
}
