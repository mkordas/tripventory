package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.ContinentalAchievementMembership
import io.tripventory.achievements.application.AchievementInputs
import io.tripventory.achievements.application.CompletedFlightFact
import io.tripventory.achievements.application.JourneyCollectorRules
import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementMembership
import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.achievements.application.AnnualDiscoveryMembership
import io.tripventory.achievements.application.countryPresenceYears
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.sights.application.SightCatalogRepository
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.CountrySealDefinition
import io.tripventory.shared.explore.UnescoKind
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.stereotype.Component
import java.util.UUID

@Configuration
class AchievementConfiguration {
    /** The shipped Achievement catalogue (TV-240), parsed and validated once at startup. */
    @Bean
    fun achievementManifest(): AchievementManifest {
        val text = requireNotNull(javaClass.classLoader.getResource(CATALOGUE)) { "Missing $CATALOGUE" }.readText()
        return AchievementManifest.parse(text)
    }

    private companion object {
        const val CATALOGUE = "catalogue/achievements.json"
    }
}

/**
 * Membership for the country-based Achievement sets, read from the country catalogue:
 * `UN_193_COUNTRIES` (UN member-state category) and `ISO_249_TERRITORIES` (ISO 3166-1 entities).
 * Entity TP is credited only for ISO 3166-1 entities, the canonical baseline, so a sovereign and its replacing
 * constituents can never both score (OD-04). Countries without a visitor estimate earn no TP (never guessed).
 */
@Component
class CountryAchievementMembership(
    private val countries: CountryCatalogService,
    private val depth: CountryDepthMembership,
    private val worldSets: WorldSetCatalogLoader,
) {
    private val continents by lazy { ContinentalAchievementMembership() }
    private val countrySeals by lazy {
        worldSets.catalog.publishedCountrySeals.map { seal ->
            CountrySealDefinition(seal.slug, seal.memberIso3.mapTo(linkedSetOf()) { it.uppercase() })
        }
    }

    fun load(userId: UUID): Set<UUID> = countries.visitedCountryIds(userId)

    /** Fixed ISO-249 visited country IDs independent of personal lens toggles (TV-349 Country Seals). */
    fun loadCanonicalCountryIds(userId: UUID): Set<UUID> = countries.canonicalVisitedCountryIds(userId)

    fun resolve(
        countryIds: Set<UUID>,
        presenceYears: Map<UUID, Set<Int?>>? = null,
        footprint: io.tripventory.shared.domain.footprint.FootprintResult? = null,
        sightSets: Map<String, Set<String>> = emptyMap(),
        completedFlights: List<CompletedFlightFact>? = null,
        canonicalCountryIds: Set<UUID>? = null,
    ): ResolvedMembership {
        // Many Doors and Country Seals use fixed ISO editions, independent of the user's chosen country lens.
        // Reuse the same catalogue query, while preserving all legacy sets' original membership.
        val journeyCountries = if (completedFlights != null && footprint?.transportArrivals?.isNotEmpty() == true) {
            footprint.territorialUnits.keys.mapTo(hashSetOf(), UUID::fromString)
        } else emptySet()
        val sealCountryIds = canonicalCountryIds ?: countryIds
        val allMembers = countries.countryMembers(countryIds + journeyCountries + sealCountryIds)
        val members = allMembers.filter { it.geoEntityId in countryIds }
        val canonicalIso3 = allMembers
            .filter { it.geoEntityId in sealCountryIds && "ISO_3166_1_ENTITY" in it.categoryCodes }
            .mapNotNullTo(hashSetOf()) { it.isoAlpha3?.uppercase() }
        val sealAwards = AchievementEvaluator.evaluateCountrySeals(countrySeals, canonicalIso3)
        val modeSets = if (footprint != null && completedFlights != null) {
            val iso = allMembers.filter { "ISO_3166_1_ENTITY" in it.categoryCodes }.mapTo(hashSetOf()) { it.geoEntityId.toString() }
            mapOf(JourneyCollectorRules.MANY_DOORS to JourneyCollectorRules.manyDoors(footprint, completedFlights, iso))
        } else emptyMap()
        val bestYear = AnnualDiscoveryMembership.bestYear(members, presenceYears)
        fun ids(category: String) = members.filter { category in it.categoryCodes }.mapTo(linkedSetOf()) { it.geoEntityId.toString() }
        return ResolvedMembership(
            countryCodes = members.mapNotNull { item -> item.isoAlpha3?.let { item.geoEntityId.toString() to it } }.toMap(),
            collected = mapOf(UN_SET to ids("UN_MEMBER_STATE"), ISO_SET to ids("ISO_3166_1_ENTITY")) + continents.resolve(members) +
                bestYear?.let { mapOf(AnnualDiscoveryMembership.SET_ID to it.countryIds) }.orEmpty() +
                AnnualDiscoveryMembership.patterns(members, presenceYears) + depth.resolve(members, footprint, sightSets) + modeSets,
            periodYears = bestYear?.year?.let { mapOf(AnnualDiscoveryMembership.SET_ID to it) }.orEmpty(),
            tpEntities = members.filter { "ISO_3166_1_ENTITY" in it.categoryCodes }.mapNotNull { item ->
                CountryRarity.of(item.annualVisitors)?.let { CanonicalTpEntity(item.geoEntityId.toString(), it.tier) }
            },
            keyedAwards = sealAwards,
        )
    }

    fun resolvedSets(): Set<String> = setOf(UN_SET, ISO_SET, JourneyCollectorRules.MANY_DOORS) + ContinentalAchievementMembership.SET_IDS + setOf(AnnualDiscoveryMembership.SET_ID, AnnualDiscoveryMembership.CONSECUTIVE_SET, AnnualDiscoveryMembership.DECADES_SET) + CountryDepthMembership.SET_IDS

    private companion object {
        const val UN_SET = "UN_193_COUNTRIES"
        const val ISO_SET = "ISO_249_TERRITORIES"
    }
}

/**
 * Membership for the World Set-backed Achievement sets (TV-292): `WORLD_ICONS_250` is the curated icon collection,
 * `ISLANDS_AND_NATURE` is the union of the island, national-park, peak/volcano and waterfall/cave/desert collections.
 * [load] reads the user's visited places once per collection (`O(U)`); [collectedBySet] then resolves any supplied places
 * by ID. These sets earn no entity TP yet: sight tiers are not catalogued, and TP is never guessed (Tier E).
 */
@Component
class SightAchievementMembership(
    private val sights: SightCatalogRepository,
) {
    fun load(userId: UUID): Set<UUID> =
        (listOf(WORLD_ICONS_COLLECTION, UNESCO_COLLECTION) + NATURE_COLLECTIONS).flatMapTo(linkedSetOf()) { sights.findVisitedGeoEntityIds(userId, it) }

    fun collectedBySet(placeIds: Set<UUID>): Map<String, Set<String>> {
        val byCollection = sights.findCollectionMembers(placeIds, listOf(WORLD_ICONS_COLLECTION) + NATURE_COLLECTIONS)
        fun idsIn(codes: List<String>) = codes.flatMapTo(linkedSetOf()) { byCollection[it].orEmpty().map(UUID::toString) }
        return buildMap {
            put(WORLD_ICONS_SET, idsIn(listOf(WORLD_ICONS_COLLECTION)))
            put(ISLANDS_AND_NATURE_SET, idsIn(NATURE_COLLECTIONS))
            sights.resolveUnescoKinds(placeIds)?.let { kinds ->
                put(UNESCO_SET, kinds.keys.mapTo(linkedSetOf(), UUID::toString))
                UnescoKind.entries.forEach { kind ->
                    put("UNESCO_${kind.name}", kinds.filterValues { it == kind }.keys.mapTo(linkedSetOf(), UUID::toString))
                }
            }
        }
    }

    fun resolvedSets(): Set<String> = buildSet {
        add(WORLD_ICONS_SET)
        add(ISLANDS_AND_NATURE_SET)
        if (sights.unescoEditionAvailable()) {
            add(UNESCO_SET)
            UnescoKind.entries.forEach { add("UNESCO_${it.name}") }
        }
    }

    private companion object {
        const val UNESCO_SET = "UNESCO_SITES"
        const val UNESCO_COLLECTION = "WORLD_UNESCO"
        const val WORLD_ICONS_SET = "WORLD_ICONS_250"
        const val ISLANDS_AND_NATURE_SET = "ISLANDS_AND_NATURE"
        const val WORLD_ICONS_COLLECTION = "WORLD_ICONS_250"
        val NATURE_COLLECTIONS = listOf(
            "WORLD_ISLANDS",
            "WORLD_NATIONAL_PARKS",
            "WORLD_PEAKS_VOLCANOES",
            "WORLD_WATERFALLS_CAVES_DESERTS",
        )
    }
}

/** The one [AchievementMembershipSource] the service sees: country sets, flight-derived airport and aircraft sets, and sight sets. */
@Component
class CompositeAchievementMembership(
    private val countries: CountryAchievementMembership,
    private val flights: FlightAchievementMembership,
    private val sights: SightAchievementMembership,
    private val footprint: UserFootprintService,
    private val journeys: JourneyCollectorMembership,
) : AchievementMembershipSource {
    override fun load(userId: UUID): AchievementInputs {
        val flightInputs = flights.load(userId)
        val presence = footprint.footprint(userId)
        return flightInputs.copy(
            countryIds = countries.load(userId),
            placeIds = sights.load(userId),
            countryPresenceYears = presence.countryPresenceYears(),
            footprint = presence,
            canonicalCountryIds = countries.loadCanonicalCountryIds(userId),
        )
    }

    override fun resolve(userId: UUID): ResolvedMembership = resolve(load(userId))

    override fun resolve(inputs: AchievementInputs): ResolvedMembership {
        val sightSets = sights.collectedBySet(inputs.placeIds)
        val c = countries.resolve(
            inputs.countryIds,
            inputs.countryPresenceYears,
            inputs.footprint,
            sightSets,
            inputs.completedFlightFacts,
            inputs.canonicalCountryIds,
        )
        val f = flights.resolve(inputs)
        val collected = c.collected + f.collected + sightSets + journeys.resolve(inputs)
        return ResolvedMembership(
            collected, c.tpEntities + f.tpEntities, collected.keys, f.measuredCounts, c.periodYears,
            monthlyFlights = f.monthlyFlights, countryCodes = c.countryCodes, airportCodes = f.airportCodes,
            keyedAwards = c.keyedAwards,
        )
    }

    override fun checklists(resolved: ResolvedMembership, language: String) =
        CabinetRosters.checklists(resolved, language) + flights.checklists(resolved) + journeys.checklists(resolved, language)

    override fun collectedBySet(userId: UUID): Map<String, Set<String>> = resolve(userId).collected

    override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = resolve(userId).tpEntities

    override fun resolvedSets(): Set<String> = countries.resolvedSets() + flights.resolvedSets() + sights.resolvedSets() + io.tripventory.achievements.application.JourneyCollectorRules.SET_IDS
}
