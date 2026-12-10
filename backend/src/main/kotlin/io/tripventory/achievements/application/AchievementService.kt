package io.tripventory.achievements.application

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.achievements.AchievementEvaluator
import io.tripventory.shared.domain.achievements.AchievementManifest
import io.tripventory.shared.domain.achievements.CanonicalTpEntity
import io.tripventory.shared.domain.achievements.ExplorerRank
import io.tripventory.shared.domain.achievements.FamilyProgress
import io.tripventory.shared.domain.achievements.TpScore
import io.tripventory.shared.domain.achievements.TpScoreCalculator
import org.springframework.stereotype.Service
import java.util.UUID

/** Resolves the distinct canonical member IDs a user holds for each Achievement set (read-time, nothing stored). */
interface AchievementMembershipSource {
    /** Keys are set ids from the manifest; values are canonical member IDs the user holds. */
    fun collectedBySet(userId: UUID): Map<String, Set<String>>

    /** Entities that earn entity TP for this user (canonical IDs with their fixed tier). */
    fun tpEntities(userId: UUID): List<CanonicalTpEntity>

    /** Set ids this source resolves; every other set reports zero progress and `resolved = false`. */
    fun resolvedSets(): Set<String>
}

data class TierEvidence(val tier: RarityTier, val threshold: Int, val unlocked: Boolean, val evidenceIds: List<String>)

data class FamilyView(
    val familyId: String,
    val titleKey: String,
    val setId: String,
    /** False when this family's set has no membership source yet; its count is then not a real progress figure. */
    val resolved: Boolean,
    val collected: Int?,
    val total: Int?,
    val highest: RarityTier?,
    val next: RarityTier?,
    val tiers: List<TierEvidence>,
)

data class AchievementsView(
    val totalTp: TpScore,
    /** Explorer Rank name (OD-12, derived from total TP); null while the user has no TP. */
    val explorerRank: String?,
    val families: List<FamilyView>,
)

@Service
class AchievementService(
    private val manifest: AchievementManifest,
    private val membership: AchievementMembershipSource,
) {
    fun achievements(userId: UUID): AchievementsView {
        val collected = membership.collectedBySet(userId)
        val progress = AchievementEvaluator.evaluate(manifest, collected)
        val progressByFamily: Map<String, FamilyProgress> = progress.associateBy { it.familyId }
        val resolvedSets = membership.resolvedSets()
        val families = manifest.families.map { family ->
            val set = manifest.setsById.getValue(family.setId)
            val p: FamilyProgress = progressByFamily.getValue(family.id)
            val members = collected[family.setId].orEmpty().sorted()
            val isResolved = family.setId in resolvedSets
            FamilyView(
                familyId = family.id,
                titleKey = family.titleKey,
                setId = family.setId,
                resolved = isResolved,
                // Unresolved sets are unknown, not zero: progress fields stay null until their source lands.
                collected = if (isResolved) p.collected else null,
                total = set.total,
                highest = if (isResolved) p.highest else null,
                next = if (isResolved) p.next?.tier else null,
                // Unresolved families expose no tiers: a locked tier there would read as a real miss.
                tiers = if (!isResolved) emptyList() else family.tiers.map { tier ->
                    val unlocked = tier.tier in p.unlocked
                    TierEvidence(
                        tier = tier.tier,
                        threshold = tier.threshold,
                        unlocked = unlocked,
                        // The first `threshold` members are the evidence for this tier; locked tiers list none.
                        evidenceIds = if (unlocked) members.take(tier.threshold) else emptyList(),
                    )
                },
            )
        }
        val totalTp = TpScoreCalculator.score(membership.tpEntities(userId), progress)
        return AchievementsView(
            totalTp = totalTp,
            explorerRank = ExplorerRank.of(totalTp.total)?.name,
            families = families,
        )
    }
}
