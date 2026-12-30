package io.tripventory.achievements.application

import io.tripventory.collections.application.CollectionProgressReader
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.sets.application.CountrySealWorldSetSync
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoType
import java.util.UUID
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

data class PlaceImpactSelection(
    val placeId: UUID,
    val countryGeoEntityIds: Set<UUID>? = null,
)

data class PlaceImpactPlace(
    val placeId: UUID,
    val alreadyBeen: Boolean,
    val availableCountrySideIds: List<UUID>,
    val selectedCountrySideIds: List<UUID>,
    val requiresCountrySide: Boolean,
)

data class PlaceImpactTravelPoints(
    val beforeTotal: Int,
    val afterTotal: Int,
    val entityDelta: Int?,
    val trophyDelta: Int?,
    val totalDelta: Int?,
    val resolved: Boolean,
)

data class PlaceImpactSetProgress(
    val collectionId: UUID,
    val systemCode: String?,
    val editionToken: Long,
    val beforeCollected: Int,
    val afterCollected: Int,
    val total: Int?,
)

data class PlaceImpactTrophyTier(
    val familyId: String,
    val titleKey: String,
    val tier: RarityTier,
)

data class PlaceImpact(
    val places: List<PlaceImpactPlace>,
    val travelPoints: PlaceImpactTravelPoints,
    val setProgress: List<PlaceImpactSetProgress>,
    val newlyUnlockedTrophyTiers: List<PlaceImpactTrophyTier>,
    val unavailableFamilyIds: List<String>,
)

/** Read-only what-if over the canonical footprint projection and TV-330 evaluator; nothing is staged or written. */
@Service
class PlaceImpactService(
    private val footprint: UserFootprintService,
    private val collectionProgress: CollectionProgressReader,
    private val achievementManifest: AchievementManifest,
    private val achievementMembership: AchievementMembershipSource,
    private val flightAchievementFacts: FlightAchievementFacts,
    private val countries: CountryCatalogService,
) {
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun evaluate(userId: UUID, selections: List<PlaceImpactSelection>): PlaceImpact {
        require(selections.isNotEmpty()) { "Select at least one place" }
        require(selections.size <= MAX_SELECTED_PLACES) { "Select at most $MAX_SELECTED_PLACES places" }
        val distinct = selections.distinctBy(PlaceImpactSelection::placeId)
        require(distinct.size == selections.size) { "Each place may be selected only once" }

        val baseline = footprint.projection(userId)
        val nodes = footprint.nodesFor(userId, selections.mapTo(linkedSetOf()) { it.placeId.toString() })
        val baselineVisited = visitedIds(baseline.result)
        val placeStates = selections.map { selection ->
            val node = nodes[selection.placeId.toString()]
                ?: throw IllegalArgumentException("That place was not found")
            require(node.type == GeoType.ATTRACTION) {
                "Only attractions can be evaluated"
            }
            val sides = node.territorialUnitIds.map(UUID::fromString).sorted()
            val selected = selection.countryGeoEntityIds.orEmpty().sorted()
            require(selected.all { it in sides }) { "That country is not a country side of this place" }
            val alreadyBeen = selection.placeId in baselineVisited
            PlaceImpactPlace(
                placeId = selection.placeId,
                alreadyBeen = alreadyBeen,
                availableCountrySideIds = sides,
                selectedCountrySideIds = selected,
                requiresCountrySide = !alreadyBeen && sides.size > 1 && selected.isEmpty(),
            )
        }
        val sideSelectionComplete = placeStates.none { it.requiresCountrySide && it.selectedCountrySideIds.isEmpty() }
        val newVisits = if (sideSelectionComplete) {
            selections.filterNot { selection -> baselineVisited.contains(selection.placeId) }.map { selection ->
                val selected = selection.countryGeoEntityIds.orEmpty().map(UUID::toString)
                DirectVisitFact(
                    id = "place-impact-${selection.placeId}",
                    entityId = selection.placeId.toString(),
                    selectedTerritorialUnitId = selected.firstOrNull(),
                    additionalTerritorialUnitIds = selected.drop(1),
                )
            }
        } else emptyList()

        val after = if (newVisits.isEmpty()) baseline else
            footprint.projection(userId, baseline.facts.copy(visits = baseline.facts.visits + newVisits))
        val completedFlights = flightAchievementFacts.completedFlights(userId)
        val aircraftTypeIds = completedFlights.mapNotNullTo(linkedSetOf()) { it.aircraftTypeCode?.trim()?.uppercase()?.ifEmpty { null } }
        // Seals use fixed country evidence, not the current personal footprint lens.
        val hasSeals = achievementManifest.keyedFamilies.any { it.id == "country_seals" }
        val canonicalBefore = if (hasSeals) countries.canonicalVisitedCountryIds(userId) else null
        val canonicalAfter = if (hasSeals && newVisits.isNotEmpty())
            countries.canonicalVisitedCountryIds(userId, after) else canonicalBefore
        val beforeMembership = achievementMembership.resolve(achievementInputs(baseline.result, aircraftTypeIds, completedFlights, canonicalBefore))
        // An already collected or unresolved selection has no new visits. Reuse the
        // evaluated membership instead of repeating its grouped catalogue lookups.
        val afterMembership = if (newVisits.isEmpty()) beforeMembership
            else achievementMembership.resolve(achievementInputs(after.result, aircraftTypeIds, completedFlights, canonicalAfter))
        val fallbackResolvedSets by lazy { achievementMembership.resolvedSets() }
        val resolvedSets = (beforeMembership.resolvedSets ?: fallbackResolvedSets)
            .intersect(afterMembership.resolvedSets ?: fallbackResolvedSets)
        val resolvedFamilyIds = achievementManifest.families
            .filter { it.setId in resolvedSets }
            .mapTo(linkedSetOf()) { it.id }
        val beforeProgress = AchievementEvaluator.evaluate(achievementManifest, beforeMembership.collected, beforeMembership.measuredCounts.filterKeys { it in resolvedSets })
            .filter { it.familyId in resolvedFamilyIds }
        val afterProgress = AchievementEvaluator.evaluate(achievementManifest, afterMembership.collected, afterMembership.measuredCounts.filterKeys { it in resolvedSets })
            .filter { it.familyId in resolvedFamilyIds }
        val declaredKeyedFamilies = achievementManifest.keyedFamilies.mapTo(hashSetOf()) { it.id }
        val beforeTp = TpScoreCalculator.score(beforeMembership.tpEntities, beforeProgress,
            beforeMembership.keyedAwards.filter { it.familyId in declaredKeyedFamilies })
        val afterTp = if (sideSelectionComplete) TpScoreCalculator.score(afterMembership.tpEntities, afterProgress,
            afterMembership.keyedAwards.filter { it.familyId in declaredKeyedFamilies }) else beforeTp
        val unavailableFamilyIds = achievementManifest.families
            .filter { it.setId !in resolvedSets }
            .map { it.id }
        val evaluationResolved = sideSelectionComplete && unavailableFamilyIds.isEmpty()
        val beforeTiers = beforeProgress.flatMapTo(linkedSetOf()) { family -> family.unlocked.map { family.familyId to it } }
        val afterTiers = afterProgress.flatMapTo(linkedSetOf()) { family -> family.unlocked.map { family.familyId to it } }

        return PlaceImpact(
            places = placeStates,
            travelPoints = PlaceImpactTravelPoints(
                beforeTotal = beforeTp.total,
                afterTotal = afterTp.total,
                entityDelta = if (sideSelectionComplete) afterTp.entityTp - beforeTp.entityTp else null,
                trophyDelta = if (evaluationResolved) afterTp.trophyTp - beforeTp.trophyTp else null,
                totalDelta = if (evaluationResolved) afterTp.total - beforeTp.total else null,
                resolved = evaluationResolved,
            ),
            setProgress = if (sideSelectionComplete) setProgressChanges(
                beforeVisited = baselineVisited,
                afterVisited = visitedIds(after.result),
                canonicalBefore = canonicalBefore,
                canonicalAfter = canonicalAfter,
            ) else emptyList(),
            newlyUnlockedTrophyTiers = if (sideSelectionComplete) (afterTiers - beforeTiers)
                .sortedWith(compareBy({ it.first }, { it.second }))
                .map { (familyId, tier) ->
                    PlaceImpactTrophyTier(
                        familyId = familyId,
                        titleKey = achievementManifest.families.single { it.id == familyId }.titleKey,
                        tier = tier,
                    )
                }
            else emptyList(),
            unavailableFamilyIds = unavailableFamilyIds,
        )
    }

    private fun setProgressChanges(
        beforeVisited: Set<UUID>, afterVisited: Set<UUID>,
        canonicalBefore: Set<UUID>?, canonicalAfter: Set<UUID>?,
    ): List<PlaceImpactSetProgress> {
        val ordinary = progressChanges(beforeVisited, afterVisited, seals = false)
        val seals = if (canonicalBefore != null && canonicalAfter != null)
            progressChanges(canonicalBefore, canonicalAfter, seals = true) else emptyList()
        return (ordinary + seals).sortedBy { it.collectionId }
    }

    private fun progressChanges(beforeVisited: Set<UUID>, afterVisited: Set<UUID>, seals: Boolean): List<PlaceImpactSetProgress> {
        val changedVisited = (beforeVisited - afterVisited) + (afterVisited - beforeVisited)
        if (changedVisited.isEmpty()) return emptyList()
        val affectedSets = collectionProgress.progress(changedVisited, collectionIds = null)
            .filter { (it.systemCode?.startsWith(CountrySealWorldSetSync.SYSTEM_CODE_PREFIX) == true) == seals }
        if (affectedSets.isEmpty()) return emptyList()
        val collectionIds = affectedSets.map { it.collectionId }
        val before = collectionProgress.progress(beforeVisited, collectionIds).associateBy { it.collectionId }
        val after = collectionProgress.progress(afterVisited, collectionIds).associateBy { it.collectionId }
        return affectedSets.mapNotNull { set ->
            val beforeSet = before[set.collectionId] ?: return@mapNotNull null
            val afterSet = after[set.collectionId] ?: return@mapNotNull null
            val edition = set.editionToken ?: return@mapNotNull null
            if (beforeSet.editionToken != edition || afterSet.editionToken != edition) return@mapNotNull null
            val beforeCount = beforeSet.collected ?: return@mapNotNull null
            val afterCount = afterSet.collected ?: return@mapNotNull null
            PlaceImpactSetProgress(
                collectionId = set.collectionId,
                systemCode = set.systemCode,
                editionToken = edition,
                beforeCollected = beforeCount,
                afterCollected = afterCount,
                total = set.total,
            )
        }.sortedBy { it.collectionId }
    }

    private fun achievementInputs(
        result: FootprintResult,
        aircraftTypeIds: Set<String>,
        completedFlights: List<CompletedFlightFact>,
        canonicalCountries: Set<UUID>?,
    ) = AchievementInputs(
        canonicalCountryIds = canonicalCountries,
        completedFlightFacts = completedFlights,
        countryPresenceYears = result.countryPresenceYears(),
        footprint = result,
        countryIds = result.countedCountries.mapTo(linkedSetOf(), UUID::fromString),
        airportIds = completedFlights.flatMapTo(linkedSetOf()) { listOf(it.originAirportId, it.destinationAirportId) },
        aircraftTypeIds = aircraftTypeIds,
        placeIds = result.places.keys.mapTo(linkedSetOf(), UUID::fromString),
    )

    private fun visitedIds(result: FootprintResult): Set<UUID> = buildSet {
        result.cities.keys.forEach { add(UUID.fromString(it)) }
        result.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
        result.places.keys.forEach { add(UUID.fromString(it)) }
        result.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
    }

    companion object {
        const val MAX_SELECTED_PLACES = 20
    }
}
