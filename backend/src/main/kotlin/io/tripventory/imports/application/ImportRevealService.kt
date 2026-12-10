package io.tripventory.imports.application

import io.tripventory.aviation.application.AircraftTypeService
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
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.LandingClass
import io.tripventory.shared.flight.AircraftTypeInfo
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

/** Curated World Set (`SYSTEM_SET`) and its active canonical member entity IDs. */
data class SystemSetSnapshot(
    val collectionId: String,
    val systemCode: String?,
    val name: String,
    val nameKey: String?,
    val memberIds: Set<String>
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

    /** Curated `SYSTEM_SET` collections and their active member IDs. */
    fun loadSystemSets(): List<SystemSetSnapshot>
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
    private val manifest: AchievementManifest,
    private val aircraftTypeService: AircraftTypeService
) {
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
            userFacts.visits.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add) }
        }
        val nodes = if (touchedEntityIds.isEmpty()) emptyMap() else footprintRepository.loadNodes(userId, touchedEntityIds)

        val preFootprint = FootprintPolicy.evaluate(
            preFlights, userFacts.stops, userFacts.visits, nodes, userFacts.transitThresholdMinutes
        )
        val postFootprint = FootprintPolicy.evaluate(
            postFlights, userFacts.stops, userFacts.visits, nodes, userFacts.transitThresholdMinutes
        )

        val allCountryIds = preFootprint.countedCountries + postFootprint.countedCountries
        val countryMeta = if (allCountryIds.isEmpty()) emptyMap() else revealRepository.loadCountryMeta(allCountryIds, languageTag)

        val allAirportIds = preFootprint.airports.keys + postFootprint.airports.keys
        val airportsById = if (allAirportIds.isEmpty()) emptyMap() else revealRepository.loadAirports(allAirportIds, languageTag)
        val airportAssessments = airportsById.mapValues { (_, airport) -> AirportSnapshotService.assess(airport) }

        // 1. Newly unlocked countries (sorted rarest first, then alphabetically).
        val newCountryIds = postFootprint.countedCountries - preFootprint.countedCountries
        val newlyUnlockedCountries = newCountryIds.mapNotNull { id ->
            val meta = countryMeta[id] ?: return@mapNotNull null
            val tier = countryTier(meta)
            RevealCountryDto(
                geoEntityId = id,
                name = meta.name,
                isoAlpha2 = meta.isoAlpha2,
                isoAlpha3 = meta.isoAlpha3,
                flagEmoji = meta.flagEmoji,
                flagAssetKey = meta.flagAssetKey,
                rarityTier = tier?.name
            ) to tier
        }.sortedWith(compareByDescending<Pair<RevealCountryDto, RarityTier?>> { it.second?.ordinal ?: -1 }.thenBy { it.first.name })
            .map { it.first }

        // 2. Excluded short-transit hubs: arrival airports from this batch classified as TRANSIT
        //    whose arrival country is not counted in postFootprint (or airport has no qualifying stay landing).
        val transitByAirport = batchFlights
            .filter { postFootprint.landings[it.segment.id] == LandingClass.TRANSIT }
            .groupingBy { it.segment.arrivalAirportId }
            .eachCount()
        val excludedTransitHubs = transitByAirport.entries.mapNotNull { (airportId, count) ->
            val fp = postFootprint.airports[airportId]
            if (fp != null && fp.qualifyingStayLandings > 0) return@mapNotNull null
            val airport = airportsById[airportId] ?: return@mapNotNull null
            RevealTransitHubDto(
                airportGeoEntityId = airportId,
                iataCode = airport.iataCode,
                airportName = airport.name,
                countryName = airport.countryName,
                transitLandingsCount = count
            )
        }.sortedBy { it.iataCode ?: it.airportName }

        // 3. Newly unlocked airports & Epic..Mythic / VAULTED highlights.
        val newAirportIds = postFootprint.airports.keys - preFootprint.airports.keys
        val rareAirports = newAirportIds.mapNotNull { airportId ->
            val airport = airportsById[airportId] ?: return@mapNotNull null
            val assessment = airportAssessments[airportId] ?: return@mapNotNull null
            val tier = assessment.tier ?: return@mapNotNull null
            if (!assessment.isVaulted && tier < RarityTier.EPIC) return@mapNotNull null
            RevealAirportDto(
                geoEntityId = airportId,
                iataCode = airport.iataCode,
                name = airport.name,
                cityName = airport.cityName,
                countryName = airport.countryName,
                rarityTier = tier.name,
                vaulted = assessment.isVaulted,
                traits = assessment.traits.map { it.name }.sorted()
            ) to Pair(assessment.isVaulted, tier.ordinal)
        }.sortedWith(
            compareByDescending<Pair<RevealAirportDto, Pair<Boolean, Int>>> { it.second.first }
                .thenByDescending { it.second.second }
                .thenBy { it.first.iataCode ?: it.first.name }
        ).map { it.first }

        // 4. AircraftRarity fleet highlights.
        val aircraftCatalogue = aircraftTypeService.all().associate {
            it.icao.uppercase() to AircraftTypeInfo(it.icao.uppercase(), it.label, it.produced, it.classic)
        }
        val preAircraft = revealRepository.loadPreExistingAircraft(userId, batchActivityIds)
        val batchAircraft = batchFlights.map { FlownAircraft(it.aircraftTypeCode, it.aircraftRegistration) }
        val preFleet = PersonalFleet.build(preAircraft, aircraftCatalogue)
        val postFleet = PersonalFleet.build(preAircraft + batchAircraft, aircraftCatalogue)
        val preTypes = preFleet.mapTo(mutableSetOf()) { it.typeCode }
        val batchTypeCounts = batchAircraft
            .mapNotNull { it.typeCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty) }
            .groupingBy { it }
            .eachCount()
        val fleetHighlights = postFleet
            .filter { it.typeCode in batchTypeCounts }
            .filter { entry ->
                val tier = entry.rarity?.tier
                entry.typeCode !in preTypes || (tier != null && tier >= RarityTier.RARE)
            }
            .map { entry ->
                RevealAircraftDto(
                    typeCode = entry.typeCode,
                    label = entry.label,
                    rarityTier = entry.rarity?.tier?.name,
                    flightsCount = batchTypeCounts[entry.typeCode] ?: entry.flights,
                    isNewType = entry.typeCode !in preTypes
                )
            }

        // 5. Populated World Sets (`SYSTEM_SET`).
        val preVisitedIds = visitedIds(preFootprint)
        val postVisitedIds = visitedIds(postFootprint)
        val populatedWorldSets = revealRepository.loadSystemSets().mapNotNull { set ->
            val before = set.memberIds.count { it in preVisitedIds }
            val after = set.memberIds.count { it in postVisitedIds }
            val delta = after - before
            if (delta <= 0) return@mapNotNull null
            RevealWorldSetDto(
                collectionId = set.collectionId,
                systemCode = set.systemCode,
                name = set.name,
                nameKey = set.nameKey,
                beforeCount = before,
                afterCount = after,
                delta = delta,
                totalCount = set.memberIds.size
            )
        }.sortedWith(compareByDescending<RevealWorldSetDto> { it.delta }.thenBy { it.name })

        // 6. Retroactively unlocked 6-tier Trophies + TP delta.
        val preCollected = buildAchievementSets(preFootprint, countryMeta, airportAssessments, preFleet)
        val postCollected = buildAchievementSets(postFootprint, countryMeta, airportAssessments, postFleet)
        val preProgress = AchievementEvaluator.evaluate(manifest, preCollected)
        val postProgress = AchievementEvaluator.evaluate(manifest, postCollected)

        val preUnlockedByFamily = preProgress.associate { it.familyId to it.unlocked.toSet() }
        val familiesById = manifest.families.associateBy { it.id }
        val unlockedTrophies = postProgress.flatMap { post ->
            val before = preUnlockedByFamily[post.familyId].orEmpty()
            val family = familiesById.getValue(post.familyId)
            val thresholds = family.tiers.associate { it.tier to it.threshold }
            post.unlocked
                .filter { it !in before }
                .map { tier ->
                    RevealTrophyDto(
                        familyId = post.familyId,
                        titleKey = family.titleKey,
                        setId = post.setId,
                        tier = tier.name,
                        threshold = thresholds.getValue(tier),
                        collected = post.collected,
                        trophyBonusTp = tier.trophyBonusTp
                    )
                }
        }.sortedWith(compareByDescending<RevealTrophyDto> { RarityTier.valueOf(it.tier).ordinal }.thenBy { it.familyId })

        val preTp = TpScoreCalculator.score(buildTpEntities(preFootprint, countryMeta, airportAssessments, preFleet), preProgress)
        val postTp = TpScoreCalculator.score(buildTpEntities(postFootprint, countryMeta, airportAssessments, postFleet), postProgress)

        return ImportRevealDto(
            batchId = batchId.toString(),
            importedFlightsCount = batchFlights.size,
            transitThresholdMinutes = userFacts.transitThresholdMinutes,
            newlyUnlockedCountries = newlyUnlockedCountries,
            excludedTransitHubs = excludedTransitHubs,
            newlyUnlockedAirportsCount = newAirportIds.size,
            rareAirports = rareAirports,
            fleetHighlights = fleetHighlights,
            populatedWorldSets = populatedWorldSets,
            unlockedTrophies = unlockedTrophies,
            tpBefore = preTp.total,
            tpAfter = postTp.total,
            tpDelta = (postTp.total - preTp.total).coerceAtLeast(0),
            entityTpDelta = (postTp.entityTp - preTp.entityTp).coerceAtLeast(0),
            trophyTpDelta = (postTp.trophyTp - preTp.trophyTp).coerceAtLeast(0)
        )
    }

    private fun visitedIds(footprint: FootprintResult): Set<String> =
        footprint.cities.keys + footprint.territorialUnits.keys + footprint.places.keys +
            footprint.airports.filterValues { it.states.isNotEmpty() }.keys

    private fun countryTier(meta: RevealCountryMeta): RarityTier? =
        CountryRarity.of(TouristArrivals.of(meta.isoAlpha2, meta.mapKey))?.tier

    private fun buildAchievementSets(
        footprint: FootprintResult,
        countryMeta: Map<String, RevealCountryMeta>,
        airportAssessments: Map<String, io.tripventory.shared.offline.airports.AirportRarityAssessment>,
        fleet: List<io.tripventory.shared.flight.FleetEntry>
    ): Map<String, Set<String>> {
        val sets = mutableMapOf<String, Set<String>>()
        val unCountries = footprint.countedCountries.filterTo(linkedSetOf()) { id ->
            countryMeta[id]?.categoryCodes?.contains("UN_MEMBER_STATE") == true
        }
        val isoTerritories = footprint.countedCountries.filterTo(linkedSetOf()) { id ->
            !countryMeta[id]?.isoAlpha2.isNullOrBlank()
        }
        val rareAirports = footprint.airports.keys.filterTo(linkedSetOf()) { id ->
            val tier = airportAssessments[id]?.tier
            tier != null && tier >= RarityTier.RARE
        }
        val vaultedAirports = footprint.airports.keys.filterTo(linkedSetOf()) { id ->
            airportAssessments[id]?.isVaulted == true
        }
        val rareAircraft = fleet.filter { it.rarity != null && it.rarity!!.tier >= RarityTier.RARE }
            .mapTo(linkedSetOf()) { it.typeCode }

        if ("UN_193_COUNTRIES" in manifest.setsById) sets["UN_193_COUNTRIES"] = unCountries
        if ("ISO_249_TERRITORIES" in manifest.setsById) sets["ISO_249_TERRITORIES"] = isoTerritories
        if ("AIRPORTS_RARE_OR_BETTER" in manifest.setsById) sets["AIRPORTS_RARE_OR_BETTER"] = rareAirports
        if ("AIRPORTS_VAULTED" in manifest.setsById) sets["AIRPORTS_VAULTED"] = vaultedAirports
        if ("AIRCRAFT_RARE_OR_BETTER" in manifest.setsById) sets["AIRCRAFT_RARE_OR_BETTER"] = rareAircraft
        return sets
    }

    private fun buildTpEntities(
        footprint: FootprintResult,
        countryMeta: Map<String, RevealCountryMeta>,
        airportAssessments: Map<String, io.tripventory.shared.offline.airports.AirportRarityAssessment>,
        fleet: List<io.tripventory.shared.flight.FleetEntry>
    ): List<CanonicalTpEntity> = buildList {
        footprint.countedCountries.forEach { id ->
            val tier = countryMeta[id]?.let(::countryTier) ?: return@forEach
            add(CanonicalTpEntity(id = "country:$id", tier = tier))
        }
        footprint.airports.keys.forEach { id ->
            val tier = airportAssessments[id]?.tier ?: return@forEach
            add(CanonicalTpEntity(id = "airport:$id", tier = tier))
        }
        fleet.forEach { entry ->
            val tier = entry.rarity?.tier ?: return@forEach
            add(CanonicalTpEntity(id = "aircraft:${entry.typeCode}", tier = tier))
        }
    }
}
