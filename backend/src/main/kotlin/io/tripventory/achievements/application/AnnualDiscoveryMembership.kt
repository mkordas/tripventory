package io.tripventory.achievements.application

import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.shared.domain.footprint.FootprintResult
import java.util.UUID

/** Canonical counted presence, with every dated or undated witness retained for first-year attribution. */
internal fun FootprintResult.countryPresenceYears(): Map<UUID, Set<Int?>> =
    countedCountries.associate { country ->
        UUID.fromString(country) to territorialUnits[country].orEmpty().mapTo(linkedSetOf()) { it.occurredOn?.year }
    }

/** Best single calendar year, not a reward for every year or a count of repeat visits. */
internal object AnnualDiscoveryMembership {
    const val SET_ID = "BEST_YEAR_NEW_UN_COUNTRIES"

    data class BestYear(val year: Int?, val countryIds: Set<String>)

    fun bestYear(members: List<CountryMemberFact>, years: Map<UUID, Set<Int?>>?): BestYear? {
        if (years == null) return null // ID-only callers cannot establish temporal attribution.
        val firstYears = members.asSequence().filter { "UN_MEMBER_STATE" in it.categoryCodes }.mapNotNull { country ->
            val presence = years[country.geoEntityId].orEmpty()
            // An undated known visit could be earlier than any dated witness.
            if (null in presence) null else presence.filterNotNull().minOrNull()?.let { it to country.geoEntityId.toString() }
        }.groupBy({ it.first }, { it.second })
        val best = firstYears.entries.sortedWith(compareByDescending<Map.Entry<Int, List<String>>> { it.value.distinct().size }
            .thenBy { it.key }).firstOrNull()
        return BestYear(best?.key, best?.value.orEmpty().toSet())
    }

    fun resolve(members: List<CountryMemberFact>, years: Map<UUID, Set<Int?>>?): Map<String, Set<String>> =
        bestYear(members, years)?.let { mapOf(SET_ID to it.countryIds) }.orEmpty()
}
