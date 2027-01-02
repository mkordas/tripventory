package io.tripventory.shared.domain.reveal

import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind

/**
 * Same-edition, already-resolved collectible state (TV-392). Callers supply canonical IDs and unlocked
 * trophy-tier pairs after evaluation — never raw facts. TV-331 wires real reads; fixtures power tests and TV-332.
 *
 * [eligibleItemCount] is the count of eligible actual items under the same rules used for First Stamp
 * (zero → positive is the only FIRST_ITEM transition).
 */
data class ResolvedCollectibles(
    val entityIds: Set<String> = emptySet(),
    val completedSetIds: Set<String> = emptySet(),
    val unlockedTrophyTiers: Set<UnlockedTrophyTier> = emptySet(),
    val eligibleItemCount: Int = 0,
)

/** One unlocked trophy tier, keyed by family/curiosity [refId] and [tier] (`RarityTier.name`). */
data class UnlockedTrophyTier(
    val refId: String,
    val tier: String,
)

/**
 * Pure deterministic discovery diff over resolved before/after inputs (pinned confirmed-change contract).
 * No scoring, mutations or I/O.
 */
object ConfirmedChangeDiff {
    const val MAX_DISCOVERIES = 100

    /** Reserved [DiscoveryDto.refId] for [DiscoveryKind.FIRST_ITEM] (and the First Stamp trophy identity). */
    const val FIRST_STAMP_REF_ID = "FIRST_STAMP"

    private val kindPriority = mapOf(
        DiscoveryKind.FIRST_ITEM to 0,
        DiscoveryKind.SET_COMPLETED to 1,
        DiscoveryKind.TROPHY_TIER to 2,
        DiscoveryKind.NEW_ENTITY to 3,
    )

    /** Stable discovery key: `kind:refId` or `kind:refId:tier`. */
    fun discoveryKey(kind: DiscoveryKind, refId: String, tier: String? = null): String =
        if (tier != null) "${kind.name}:$refId:$tier" else "${kind.name}:$refId"

    /**
     * Diff [before] → [after] under one edition. Counts are passthrough for the mutation result.
     * Output order: FIRST_ITEM, SET_COMPLETED, TROPHY_TIER, NEW_ENTITY; within a kind, canonical key order.
     * When FIRST_ITEM is present, a TROPHY_TIER with [FIRST_STAMP_REF_ID] is omitted (same logical award).
     */
    fun diff(
        before: ResolvedCollectibles,
        after: ResolvedCollectibles,
        accepted: Int = 0,
        skipped: Int = 0,
        duplicate: Int = 0,
        pending: Int = 0,
    ): ConfirmedChangeDto {
        val byKey = linkedMapOf<String, DiscoveryDto>()

        if (before.eligibleItemCount == 0 && after.eligibleItemCount > 0) {
            put(byKey, DiscoveryKind.FIRST_ITEM, FIRST_STAMP_REF_ID)
        }

        for (setId in after.completedSetIds - before.completedSetIds) {
            put(byKey, DiscoveryKind.SET_COMPLETED, setId)
        }

        for (trophy in after.unlockedTrophyTiers - before.unlockedTrophyTiers) {
            put(byKey, DiscoveryKind.TROPHY_TIER, trophy.refId, trophy.tier)
        }

        for (entityId in after.entityIds - before.entityIds) {
            put(byKey, DiscoveryKind.NEW_ENTITY, entityId)
        }

        if (byKey.containsKey(discoveryKey(DiscoveryKind.FIRST_ITEM, FIRST_STAMP_REF_ID))) {
            byKey.keys
                .filter { key ->
                    key.startsWith("${DiscoveryKind.TROPHY_TIER.name}:$FIRST_STAMP_REF_ID:")
                }
                .forEach(byKey::remove)
        }

        val ordered = byKey.values.sortedWith(
            compareBy<DiscoveryDto> { kindPriority.getValue(it.kind) }
                .thenBy { it.key },
        )
        val total = ordered.size
        return ConfirmedChangeDto(
            accepted = accepted,
            skipped = skipped,
            duplicate = duplicate,
            pending = pending,
            discoveries = ordered.take(MAX_DISCOVERIES),
            totalDiscoveries = total,
            attribution = DiscoveryAttribution.AVAILABLE,
            trophyToastSuppressionKeys = (after.unlockedTrophyTiers - before.unlockedTrophyTiers)
                .map { "${it.refId}:${it.tier}" }.distinct().sorted(),
        )
    }

    /**
     * Capture failed or coherent before/after unavailable: commit counts may still be real, but discoveries
     * stay empty and attribution is [DiscoveryAttribution.UNAVAILABLE].
     */
    fun unavailable(
        accepted: Int = 0,
        skipped: Int = 0,
        duplicate: Int = 0,
        pending: Int = 0,
    ): ConfirmedChangeDto = ConfirmedChangeDto(
        accepted = accepted,
        skipped = skipped,
        duplicate = duplicate,
        pending = pending,
        discoveries = emptyList(),
        totalDiscoveries = 0,
        attribution = DiscoveryAttribution.UNAVAILABLE,
    )

    private fun put(
        into: MutableMap<String, DiscoveryDto>,
        kind: DiscoveryKind,
        refId: String,
        tier: String? = null,
    ) {
        val key = discoveryKey(kind, refId, tier)
        if (key !in into) {
            into[key] = DiscoveryDto(key = key, kind = kind, refId = refId, tier = tier)
        }
    }
}
