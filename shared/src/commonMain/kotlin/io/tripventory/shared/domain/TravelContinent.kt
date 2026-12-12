package io.tripventory.shared.domain

/**
 * Product continent identifiers used by Curiosities, Travel DNA and Mappa Mundi.
 * These are not UN M49 region codes. Territory membership is resolved by the backend catalogue,
 * never inferred from sovereign ownership or duplicated in clients.
 */
enum class TravelContinent {
    AF, AS, EU, NA, SA, OC, AN
}
