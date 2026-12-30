package io.tripventory.shared.domain

/**
 * How rarely the world's travellers reach a country, from its estimated international leisure tourist arrivals per year (family, business and day trips excluded).
 * Pure presentation of a catalogue figure: it never changes whether a country counts as visited (domain rule 6 and 7).
 * [minVisitors] is the inclusive lower bound of the tier; the tiers are listed from the rarest to the most common.
 */
enum class CountryRarity(val minVisitors: Long) {
    MYTHIC(0),
    LEGENDARY(10_000),
    EPIC(50_000),
    RARE(250_000),
    UNCOMMON(800_000),
    COMMON(3_000_000);

    /** The shared six-tier scale this country tier sits on; the names match one to one. */
    val tier: RarityTier
        get() = when (this) {
            MYTHIC -> RarityTier.MYTHIC
            LEGENDARY -> RarityTier.LEGENDARY
            EPIC -> RarityTier.EPIC
            RARE -> RarityTier.RARE
            UNCOMMON -> RarityTier.UNCOMMON
            COMMON -> RarityTier.COMMON
        }

    companion object {
        /** The tier of a country with [annualVisitors] arrivals a year; null when the catalogue has no estimate. */
        fun of(annualVisitors: Long?): CountryRarity? {
            if (annualVisitors == null || annualVisitors < 0) return null
            return entries.last { annualVisitors >= it.minVisitors }
        }

        /**
         * The tier of a place shared by several countries: that of the most visited one, since any side reaches it.
         * Null for no country, or while any side is unknown, because that side could be the easier one.
         */
        fun mostAccessible(tiers: List<RarityTier?>): RarityTier? =
            if (tiers.any { it == null }) null else tiers.filterNotNull().minOrNull()

        /** Rarest first; countries without an estimate go last, then by name so the order is stable. */
        fun <T> rarestFirst(items: Iterable<T>, visitors: (T) -> Long?, name: (T) -> String): List<T> =
            items.sortedWith(
                compareBy<T> { visitors(it) ?: Long.MAX_VALUE }.thenBy { name(it).lowercase() }
            )
    }
}
