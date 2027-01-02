package io.tripventory.shared.domain.achievements

import io.tripventory.shared.domain.RarityTier

/**
 * Progress of one Achievement Family for one user.
 * [collected] is the number of distinct set members the user holds; [unlocked] lists every trophy tier reached (ascending);
 * [highest] is the best reached tier; [next] is the lowest tier still locked, or null when the family is complete.
 */
data class FamilyProgress(
    val familyId: String,
    val setId: String,
    val collected: Int,
    val unlocked: List<RarityTier>,
    val highest: RarityTier?,
    val next: AchievementTier?,
)

/**
 * Pure, read-time evaluation of the Achievement manifest (OD-04: fixed canonical baselines, no persistence).
 *
 * The caller supplies, per set id, the distinct member IDs the user holds. Members are counted once each, so
 * duplicates in the input never inflate a family. Keys that name no set in the manifest are rejected, so a
 * mistyped set id fails loudly instead of showing every family on it as locked.
 */
/** Tier mapping for completed Country Seals (owner decision 2026-12-11, TV-349). */
object CountrySealTier {
    fun forMemberCount(memberCount: Int): RarityTier {
        require(memberCount > 0) { "Country seal member count must be positive, was $memberCount" }
        return when {
            memberCount <= 4 -> RarityTier.COMMON
            memberCount <= 9 -> RarityTier.UNCOMMON
            memberCount <= 19 -> RarityTier.RARE
            memberCount <= 34 -> RarityTier.EPIC
            else -> RarityTier.LEGENDARY
        }
    }
}

/** Canonical ISO-3 definition of a published Country Seal for pure evaluation. */
data class CountrySealDefinition(val slug: String, val memberIso3: Set<String>)

/** One-shot keyed award (e.g. `familyId = "country_seals"`, `key = slug`) paying its tier's OD-05 trophy bonus once. */
data class KeyedAward(val familyId: String, val key: String, val tier: RarityTier)

object AchievementEvaluator {
    const val COUNTRY_SEALS_FAMILY_ID = "country_seals"

    fun evaluate(
        manifest: AchievementManifest,
        collectedBySet: Map<String, Set<String>>,
        measuredCounts: Map<String, Int> = emptyMap(),
    ): List<FamilyProgress> {
        val unknown = collectedBySet.keys - manifest.setsById.keys
        require(unknown.isEmpty()) {
            "Collected members given for unknown achievement sets: ${unknown.sorted().joinToString()}"
        }
        require(measuredCounts.all { (setId, count) ->
            manifest.setsById[setId]?.measure == AchievementMeasure.DISTANCE_KM && count >= 0
        }) { "Invalid measured achievement progress" }
        return manifest.families.map { family ->
            val collected = when (manifest.setsById.getValue(family.setId).measure) {
                AchievementMeasure.MEMBERS -> collectedBySet[family.setId]?.size ?: 0
                AchievementMeasure.DISTANCE_KM -> measuredCounts[family.setId] ?: 0
            }
            val unlocked = family.tiers.filter { collected >= it.threshold }.map { it.tier }
            FamilyProgress(
                familyId = family.id,
                setId = family.setId,
                collected = collected,
                unlocked = unlocked,
                highest = unlocked.lastOrNull(),
                next = family.tiers.firstOrNull { collected < it.threshold },
            )
        }
    }

    /**
     * Evaluates completed Country Seals against the user's fixed ISO-249 visited ISO-3 codes.
     * Each nonempty seal whose full member set is visited yields one [KeyedAward] deduplicated by slug.
     */
    fun evaluateCountrySeals(
        seals: Iterable<CountrySealDefinition>,
        visitedIso3: Set<String>,
    ): List<KeyedAward> {
        if (visitedIso3.isEmpty()) return emptyList()
        val normalized = visitedIso3.mapTo(hashSetOf()) { it.uppercase() }
        return seals
            .filter { it.memberIso3.isNotEmpty() && it.memberIso3.all { code -> code.uppercase() in normalized } }
            .distinctBy { it.slug }
            .sortedBy { it.slug }
            .map { seal ->
                KeyedAward(
                    familyId = COUNTRY_SEALS_FAMILY_ID,
                    key = seal.slug,
                    tier = CountrySealTier.forMemberCount(seal.memberIso3.size),
                )
            }
    }
}
