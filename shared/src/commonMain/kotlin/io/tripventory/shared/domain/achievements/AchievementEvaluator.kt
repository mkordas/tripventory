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
object AchievementEvaluator {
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
}
