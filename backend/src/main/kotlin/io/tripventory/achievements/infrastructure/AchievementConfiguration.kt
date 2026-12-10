package io.tripventory.achievements.infrastructure

import io.tripventory.achievements.application.AchievementMembershipSource
import io.tripventory.countries.application.CountryCatalogService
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
 * Membership for Achievement sets, read from the country catalogue.
 * Only `UN_193_COUNTRIES` is resolved here: visited entries carrying the UN member-state category.
 */
@Component
class CountryAchievementMembership(
    private val countries: CountryCatalogService,
) : AchievementMembershipSource {
    override fun collectedBySet(userId: UUID): Map<String, Set<String>> {
        val unMembers = countries.progress(userId, null).countries
            .filter { it.visited && "UN_MEMBER_STATE" in it.categoryCodes }
            .mapTo(linkedSetOf()) { it.geoEntityId.toString() }
        return mapOf(UN_SET to unMembers)
    }

    // Entity TP needs each country's rarity tier, which this source does not provide yet.
    override fun tpEntities(userId: UUID): List<CanonicalTpEntity> = emptyList()

    override fun resolvedSets(): Set<String> = setOf(UN_SET)

    private companion object {
        const val UN_SET = "UN_193_COUNTRIES"
    }
}
