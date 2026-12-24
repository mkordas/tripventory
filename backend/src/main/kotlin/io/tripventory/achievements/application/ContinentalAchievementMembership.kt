package io.tripventory.achievements.application

import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.domain.TravelContinent

/** A fixed UN-193 baseline, subdivided using the reviewed M49 mapping; never personal lens or airport transit. */
internal class ContinentalAchievementMembership {
    private val continents = ContinentCatalogLoader.loadResource()

    fun resolve(members: List<CountryMemberFact>): Map<String, Set<String>> {
        val visited = members.filter { "UN_MEMBER_STATE" in it.categoryCodes }.groupBy {
            it.isoAlpha3?.let(continents::assignmentOf)?.productContinent
        }
        return REGIONS.associate { continent ->
            "UN_CONTINENT_${continent.name}" to visited[continent].orEmpty().mapTo(linkedSetOf()) { it.geoEntityId.toString() }
        }
    }

    companion object {
        private val REGIONS = TravelContinent.entries.filter { it != TravelContinent.AN }
        val SET_IDS = REGIONS.mapTo(linkedSetOf()) { "UN_CONTINENT_${it.name}" }
    }
}
