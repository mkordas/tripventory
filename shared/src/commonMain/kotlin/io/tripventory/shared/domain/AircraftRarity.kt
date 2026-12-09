package io.tripventory.shared.domain

/**
 * How seldom an aircraft type has flown, from the number of airframes ever built. Same six tiers as every other collectible
 * ([RarityTier]); Mythic is the rarest. [minProduced] is the inclusive lower bound of airframes built; tiers are listed rarest first.
 *
 * Rules (TV-224):
 * - `>= 2,000` built is Common, `< 10` built is Mythic, whether the type is still active or long retired.
 * - A retired classic (`classic = true`, no longer produced) with fewer than [CLASSIC_MYTHIC_BELOW] airframes is Mythic as well: a
 *   handful of supersonic or pioneering airliners are icons even though they were built in the tens.
 * - An unknown or zero production count (a type never built) has no tier; it is never guessed.
 *
 * A pure, derived label: never stored, so it follows the catalogue.
 */
enum class AircraftRarity(val minProduced: Int) {
    MYTHIC(0),
    LEGENDARY(10),
    EPIC(50),
    RARE(150),
    UNCOMMON(500),
    COMMON(2_000);

    /** The shared six-tier scale this aircraft tier sits on; the names match one to one. */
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
        /** Retired classics built in fewer airframes than this are Mythic regardless of the production bands. */
        const val CLASSIC_MYTHIC_BELOW = 50

        fun of(produced: Int?, retiredClassic: Boolean = false): AircraftRarity? {
            if (produced == null || produced <= 0) return null
            if (retiredClassic && produced < CLASSIC_MYTHIC_BELOW) return MYTHIC
            return entries.last { produced >= it.minProduced }
        }
    }
}
