package io.tripventory.shared.domain

/**
 * The one six-tier rarity scale shared by countries, airports and other collectibles (OD-04, OD-05).
 * [entityTp] is the TP an entity of this tier is worth; [trophyBonusTp] is the extra TP its trophy adds.
 * The weights are fixed constants: they never depend on a catalogue figure, so one tier always scores the same.
 * Listed from the most common to the rarest.
 */
enum class RarityTier(val entityTp: Int, val trophyBonusTp: Int) {
    COMMON(10, 25),
    UNCOMMON(25, 50),
    RARE(60, 125),
    EPIC(150, 300),
    LEGENDARY(400, 750),
    MYTHIC(1000, 2000);
}
