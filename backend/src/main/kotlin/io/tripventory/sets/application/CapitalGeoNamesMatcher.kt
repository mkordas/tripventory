package io.tripventory.sets.application

import io.tripventory.shared.offline.places.PlaceSearchIndex

/**
 * Deterministic capital matching against the pinned GeoNames cities500 snapshot.
 * Used in tests; catalogue rows are resolved offline via [scripts/resolve_city_set_geonames.py].
 */
object CapitalGeoNamesMatcher {
    data class Candidate(val geonameId: Long, val primaryName: String, val population: Long)

    fun fold(value: String): String = PlaceSearchIndex.fold(value)

    fun candidateIds(countryIso2: String, capitalName: String, citiesInCountry: List<Candidate>): List<Long> {
        val target = fold(capitalName.replace(",", " ").trim())
        val matches = citiesInCountry.filter { city ->
            val primary = fold(city.primaryName)
            primary == target || primary == fold(capitalName.substringBefore(",").trim())
        }
        return matches.map { it.geonameId }.sorted()
    }
}