package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.achievements.application.FlightAchievementMembership
import io.tripventory.achievements.application.ResolvedMembership
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryCatalogService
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

/** The one [AchievementMembershipSource] the service sees: country sets plus flight-derived airport and aircraft sets. */
@Component
class CompositeAchievementMembership(
    private val countries: CountryAchievementMembership,
    private val flights: FlightAchievementMembership,
) : AchievementMembershipSource {
    override fun resolve(userId: UUID): ResolvedMembership {
        val c = countries.resolve(userId)
        val f = flights.resolve(userId)
        return ResolvedMembership(c.collected + f.collected, c.tpEntities + f.tpEntities)
    }

    override fun collectedBySet(userId: UUID): Map<String, Set<String>> = resolve(userId).collected

    override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = resolve(userId).tpEntities

    override fun resolvedSets(): Set<String> = countries.resolvedSets() + flights.resolvedSets()
}
