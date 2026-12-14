package io.tripventory.compose.countries

import io.tripventory.shared.api.CountryItemDto

/** Totals of one category selection: how many countries it counts and how many of them are visited. */
internal data class CountedSide(val total: Int, val visited: Int)

/** A country counted on one side only, with the category it is counted through on that side (empty when none). */
internal data class ComparedCountry(val item: CountryItemDto, val categoryCode: String)

/** Read-only comparison of the saved category selection with one alternative selection. */
internal data class CategoryComparison(
    val saved: CountedSide,
    val other: CountedSide,
    val onlySaved: List<ComparedCountry>,
    val onlyOther: List<ComparedCountry>
) {
    val sameCountries: Boolean get() = onlySaved.isEmpty() && onlyOther.isEmpty()
}

/**
 * Compares two category selections over the same complete catalogue. Pure: nothing is saved and no request is made.
 * Returns null when either selection is empty (preferences not loaded yet, which is not the same as a valid empty list)
 * or the catalogue is empty, so the caller can say the comparison is unavailable.
 * Countries are matched by [CountryItemDto.geoEntityId], so two sets of equal size can still differ.
 */
internal fun compareCategorySelections(countries: List<CountryItemDto>, saved: Set<String>, other: Set<String>): CategoryComparison? {
    if (saved.isEmpty() || other.isEmpty() || countries.isEmpty()) return null
    val catalogue = countries.distinctBy { it.geoEntityId }
    val savedItems = catalogue.filter { it.counts(saved) }
    val otherItems = catalogue.filter { it.counts(other) }
    val savedIds = savedItems.mapTo(hashSetOf()) { it.geoEntityId }
    val otherIds = otherItems.mapTo(hashSetOf()) { it.geoEntityId }
    return CategoryComparison(
        saved = CountedSide(savedItems.size, savedItems.count { it.visited }),
        other = CountedSide(otherItems.size, otherItems.count { it.visited }),
        onlySaved = savedItems.filter { it.geoEntityId !in otherIds }.map { ComparedCountry(it, categoryThrough(it, saved)) }.sortedBy { it.item.name },
        onlyOther = otherItems.filter { it.geoEntityId !in savedIds }.map { ComparedCountry(it, categoryThrough(it, other)) }.sortedBy { it.item.name }
    )
}

/** The first category of [item] that its side includes; the grouping key for the difference lists. */
private fun categoryThrough(item: CountryItemDto, included: Set<String>): String = item.categoryCodes.firstOrNull { it in included }.orEmpty()
