package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementMembership
import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.sights.application.SightCatalogRepository
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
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
) {
    private fun visited(userId: UUID) = countries.progress(userId, null).countries.filter { it.visited }

    fun resolve(userId: UUID): ResolvedMembership {
        val visited = visited(userId)
        return ResolvedMembership(collectedBySet(visited), tpEntities(visited))
    }

    private fun collectedBySet(visited: List<CountryItem>): Map<String, Set<String>> {
        fun ids(category: String) = visited.filter { category in it.categoryCodes }.mapTo(linkedSetOf()) { it.geoEntityId.toString() }
        return mapOf(UN_SET to ids("UN_MEMBER_STATE"), ISO_SET to ids("ISO_3166_1_ENTITY"))
    }

    private fun tpEntities(visited: List<CountryItem>): List<CanonicalTpEntity> = visited
        .filter { "ISO_3166_1_ENTITY" in it.categoryCodes }
        .mapNotNull { item ->
            CountryRarity.of(item.annualVisitors)?.let { CanonicalTpEntity(item.geoEntityId.toString(), it.tier) }
        }

    fun resolvedSets(): Set<String> = setOf(UN_SET, ISO_SET)

    private companion object {
        const val UN_SET = "UN_193_COUNTRIES"
        const val ISO_SET = "ISO_249_TERRITORIES"
    }
}

/**
 * Membership for the World Set-backed Achievement sets (TV-292): `WORLD_ICONS_250` is the curated icon collection,
 * `ISLANDS_AND_NATURE` is the union of the island, national-park, peak/volcano and waterfall/cave/desert collections.
 * Each read is the indexed per-collection visited query (`O(U)`), so a set member counts only when the user has
 * visited it. These sets earn no entity TP yet: sight tiers are not catalogued, and TP is never guessed (Tier E).
 */
@Component
class SightAchievementMembership(
    private val sights: SightCatalogRepository,
) {
    fun collectedBySet(userId: UUID): Map<String, Set<String>> {
        fun visitedIn(codes: List<String>) = codes.flatMapTo(linkedSetOf()) { code ->
            sights.findVisitedGeoEntityIds(userId, code).map(UUID::toString)
        }
        return mapOf(
            WORLD_ICONS_SET to visitedIn(listOf(WORLD_ICONS_COLLECTION)),
            ISLANDS_AND_NATURE_SET to visitedIn(NATURE_COLLECTIONS),
        )
    }

    fun resolvedSets(): Set<String> = setOf(WORLD_ICONS_SET, ISLANDS_AND_NATURE_SET)

    private companion object {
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
) : AchievementMembershipSource {
    override fun resolve(userId: UUID): ResolvedMembership {
        val c = countries.resolve(userId)
        val f = flights.resolve(userId)
        return ResolvedMembership(c.collected + f.collected + sights.collectedBySet(userId), c.tpEntities + f.tpEntities)
    }

    override fun collectedBySet(userId: UUID): Map<String, Set<String>> = resolve(userId).collected

    override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = resolve(userId).tpEntities

    override fun resolvedSets(): Set<String> = countries.resolvedSets() + flights.resolvedSets() + sights.resolvedSets()
}
