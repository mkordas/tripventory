package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier

/** A canonical `GeoEntity` (or airport / aircraft type) the user holds, with its fixed [tier]. */
data class CanonicalTpEntity(
    val id: String,
    val tier: RarityTier,
    /**
     * Non-empty when the entity is replaced by its constituents (for example UK -> England, Scotland, Wales, NI).
     * A replaced entity earns no TP itself; its replacements are credited as their own entities.
     */
    val replacedBy: Set<String> = emptySet(),
)

/** Total `TP` split into its two sources. */
data class TpScore(val entityTp: Int, val trophyTp: Int) {
    val total: Int get() = entityTp + trophyTp

    companion object {
        val ZERO = TpScore(entityTp = 0, trophyTp = 0)
    }
}

/**
 * Computes `TP` from fixed weights (`OD-05`, [RarityTier.entityTp] and [RarityTier.trophyBonusTp]).
 *
 * - Entity `TP` is awarded once per canonical ID, at the highest tier listed for it, and never for replaced entities.
 *   Sovereign/constituent replacements therefore cannot inflate the score (`OD-04`).
 * - Trophy `TP` is awarded for every unlocked tier of every family, so reaching `RARE` earns the `RARE` bonus
 *   and reaching `EPIC` as well earns the `EPIC` bonus on top.
 */
object TpScoreCalculator {
    fun score(
        entities: Iterable<CanonicalTpEntity>,
        progress: Iterable<FamilyProgress>,
        keyedAwards: Iterable<KeyedAward> = emptyList(),
    ): TpScore {
        val entityTp = entities
            .filter { it.replacedBy.isEmpty() }
            .groupBy { it.id }
            .values
            .sumOf { sameId -> sameId.maxOf { it.tier }.entityTp }
        val familyTrophyTp = progress.sumOf { family -> family.unlocked.sumOf { it.trophyBonusTp } }
        val keyedTrophyTp = keyedAwards
            .distinctBy { it.familyId to it.key }
            .sumOf { it.tier.trophyBonusTp }
        return TpScore(entityTp = entityTp, trophyTp = familyTrophyTp + keyedTrophyTp)
    }
}
