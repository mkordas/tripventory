package io.tripventory.shared.domain.reveal

import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.domain.RarityTier

/**
 * Synthetic resolved inputs and result shapes for TV-392 tests and TV-332 UI fixtures.
 * Not production attribution — TV-331 owns live capture.
 */
object ConfirmedChangeFixtures {
    fun emptyState(): ResolvedCollectibles = ResolvedCollectibles()

    fun withEligible(
        entityIds: Set<String> = emptySet(),
        completedSetIds: Set<String> = emptySet(),
        unlockedTrophyTiers: Set<UnlockedTrophyTier> = emptySet(),
        eligibleItemCount: Int = entityIds.size.coerceAtLeast(1),
    ): ResolvedCollectibles = ResolvedCollectibles(
        entityIds = entityIds,
        completedSetIds = completedSetIds,
        unlockedTrophyTiers = unlockedTrophyTiers,
        eligibleItemCount = eligibleItemCount,
    )

    fun trophy(refId: String, tier: RarityTier): UnlockedTrophyTier =
        UnlockedTrophyTier(refId = refId, tier = tier.name)

    /** Zero discoveries, AVAILABLE — retry / no new transition. */
    fun zeroAvailable(
        accepted: Int = 0,
        skipped: Int = 0,
        duplicate: Int = 0,
        pending: Int = 0,
    ): ConfirmedChangeDto = ConfirmedChangeDiff.diff(
        before = withEligible(eligibleItemCount = 1),
        after = withEligible(eligibleItemCount = 1),
        accepted = accepted,
        skipped = skipped,
        duplicate = duplicate,
        pending = pending,
    )

    fun unavailable(
        accepted: Int = 0,
        skipped: Int = 0,
        duplicate: Int = 0,
        pending: Int = 0,
    ): ConfirmedChangeDto = ConfirmedChangeDiff.unavailable(
        accepted = accepted,
        skipped = skipped,
        duplicate = duplicate,
        pending = pending,
    )

    /** First Stamp only: empty → one eligible entity. */
    fun firstStamp(entityId: String = "entity-1"): ConfirmedChangeDto = ConfirmedChangeDiff.diff(
        before = emptyState(),
        after = withEligible(entityIds = setOf(entityId), eligibleItemCount = 1),
    )
}
