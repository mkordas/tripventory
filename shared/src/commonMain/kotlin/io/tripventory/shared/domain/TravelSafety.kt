package io.tripventory.shared.domain

/**
 * A subtle seven step travel safety tier for a country, from the calmest to the most dangerous. An editorial snapshot condensed
 * from public government advisories (not live data and not official advice); it is shown only and never changes what counts as
 * visited.
 */
enum class TravelSafety(val level: Int) {
    SAFE_HAVEN(1),
    LOW_ALERT(2),
    CAUTION(3),
    HIGH_ALERT(4),
    DANGER_ZONE(5),
    RED_ZONE(6),
    NO_GO_ZONE(7);

    companion object {
        /** The tier of a catalogue [level] (1 to 7); null for a missing or out-of-range level. */
        fun of(level: Int?): TravelSafety? = entries.firstOrNull { it.level == level }
    }
}
