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

    /**
     * Successful first confirmation for TV-332: First Stamp alone (`accepted = 1`).
     * Eligible transition without a new entity ID so the modal can show FIRST_ITEM without a paired NEW_ENTITY.
     */
    fun firstStamp(accepted: Int = 1): ConfirmedChangeDto = ConfirmedChangeDiff.diff(
        before = emptyState(),
        after = withEligible(entityIds = emptySet(), eligibleItemCount = 1),
        accepted = accepted,
    )
}
