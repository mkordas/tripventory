package io.tripventory.imports.application

import io.tripventory.achievements.application.FlightAchievementFacts
import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.aviation.application.AircraftTypeService
import io.tripventory.collections.application.SetProgress
import io.tripventory.countries.application.TouristArrivals
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.api.ImportRevealDto
import io.tripventory.shared.api.RevealAircraftDto
import io.tripventory.shared.api.RevealAirportDto
import io.tripventory.shared.api.RevealCountryDto
import io.tripventory.shared.api.RevealTransitHubDto
import io.tripventory.shared.api.RevealTrophyDto
import io.tripventory.shared.api.RevealWorldSetDto
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.flight.AircraftTypeInfo
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlownAircraft
import io.tripventory.shared.flight.PersonalFleet
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.util.UUID

/** One committed flight belonging to an import batch, with optional aircraft metadata. */
data class BatchFlightFact(
    val segment: FlightSegmentFact,
    val aircraftTypeCode: String? = null,
    val aircraftRegistration: String? = null
)

/** Localized metadata for a territorial unit touched in the user's footprint. */
data class RevealCountryMeta(
    val geoEntityId: String,
    val name: String,
    val isoAlpha2: String?,
    val isoAlpha3: String?,
    val mapKey: String?,
    val flagEmoji: String?,
    val flagAssetKey: String?,
    val categoryCodes: Set<String>
)

/** Display label of a curated World Set (`SYSTEM_SET`); membership counts come from `CollectionProgressReader` (TV-372). */
data class SystemSetLabel(
    val collectionId: UUID,
    val systemCode: String?,
    val name: String,
    val nameKey: String?
)

/** Read-only `O(U)` repository for computing post-import World Reveal deltas. */
interface ImportRevealRepository {
    /** Throws `NotFoundException` if [batchId] does not exist for [userId]. Returns committed non-cancelled flights. */
    fun loadBatchFlights(userId: UUID, batchId: UUID): List<BatchFlightFact>

    /** Aircraft flown on the user's pre-existing `COMPLETED` flights (excluding [excludeActivityIds]). */
    fun loadPreExistingAircraft(userId: UUID, excludeActivityIds: Set<String>): List<FlownAircraft>

    /** Localized metadata for only the specified territorial unit IDs (`O(U)`). */
    fun loadCountryMeta(geoEntityIds: Set<String>, languageTag: String): Map<String, RevealCountryMeta>

    /** Full airport records (with rarity v2 inputs) for only the specified airport IDs (`O(U)`). */
    fun loadAirports(geoEntityIds: Set<String>, languageTag: String): Map<String, Airport>

    /** Grouped progress of the curated sets touched by [collectedIds] (or only [collectionIds]); no member lists are loaded. */
    fun loadSetProgress(collectedIds: Set<UUID>, collectionIds: Collection<UUID>?): List<SetProgress>

    /** Display labels for only the given `SYSTEM_SET` ids. */
    fun loadSystemSetLabels(collectionIds: Set<UUID>): Map<UUID, SystemSetLabel>
}

/**
 * Computes the pre/post-import footprint & trophy delta for a committed import batch (`TV-255`).
 *
 * Strictly Tier-B read-time projection (`RV-01`): derives pre-import state by excluding the batch's
 * committed flight IDs from the user's facts and post-import state by including them, never mutating
 * or writing synthetic visit rows.
 */
@Service
class ImportRevealService(
    private val footprintRepository: UserFootprintRepository,
    private val revealRepository: ImportRevealRepository,
    manifest: AchievementManifest,
    membership: AchievementMembershipSource,
    aircraftTypeService: AircraftTypeService,
    flightAchievementFacts: FlightAchievementFacts? = null,
) {
    private val evaluator = TravelRevealEvaluator(revealRepository, manifest, membership, aircraftTypeService, flightAchievementFacts)

    @Transactional(readOnly = true)
    fun reveal(userId: UUID, batchId: UUID, languageTag: String = "en"): ImportRevealDto {
        val batchFlights = revealRepository.loadBatchFlights(userId, batchId)
        val userFacts = footprintRepository.loadFacts(userId)

        val batchActivityIds = batchFlights.mapTo(linkedSetOf()) { it.segment.id }
        val preFlights = userFacts.flights.filter { it.id !in batchActivityIds }
        val postFlights = preFlights + batchFlights.map { it.segment }

        val touchedEntityIds = buildSet {
            postFlights.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
            userFacts.stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
            userFacts.visits.forEach { add(it.entityId); addAll(it.allSelectedTerritorialUnitIds) }
        }
        val nodes = if (touchedEntityIds.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touchedEntityIds)

        val preFootprint = FootprintPolicy.evaluate(
            preFlights, userFacts.stops, userFacts.visits, nodes, userFacts.transitThresholdMinutes, userFacts.achievements
        )
        val postFootprint = FootprintPolicy.evaluate(
            postFlights, userFacts.stops, userFacts.visits, nodes, userFacts.transitThresholdMinutes, userFacts.achievements
        )
        val preAircraft = evaluator.loadPreExistingAircraft(userId, batchActivityIds)

        return evaluator.evaluate(
            userId = userId,
            operationId = batchId,
            preFootprint = preFootprint,
            postFootprint = postFootprint,
            preAircraft = preAircraft,
            addedFlights = batchFlights,
            transitThresholdMinutes = userFacts.transitThresholdMinutes,
            languageTag = languageTag
        )
    }
}
