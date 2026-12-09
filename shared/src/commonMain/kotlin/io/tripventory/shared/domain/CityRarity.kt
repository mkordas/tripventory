package io.tripventory.shared.domain

/**
 * Rarity of a city, shown only for national capitals and the curated World Top Cities 250 (OD-11).
 * Any other city returns null: it is derived internally and never surfaced as progress.
 * Uses the same cited-visitors-else-accessibility rule as [PlaceRarity] (RV-03).
 */
object CityRarity {
    fun of(isNationalCapital: Boolean, isTopCity250: Boolean, inputs: PlaceRarityInputs): PlaceRarityResult? =
        if (isNationalCapital || isTopCity250) PlaceRarity.of(inputs) else null
}
