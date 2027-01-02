package io.tripventory.compose.imports

import io.tripventory.shared.api.AchievementFamilyDto
import io.tripventory.shared.api.ConfirmedChangeDto
import io.tripventory.shared.api.DiscoveryAttribution
import io.tripventory.shared.api.DiscoveryDto
import io.tripventory.shared.api.DiscoveryKind
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.domain.reveal.ConfirmedChangeDiff

internal const val BATCH_REVIEW_KEY_LIMIT = ConfirmedChangeDiff.MAX_DISCOVERIES

internal enum class ConfirmedChangeNextAction {
    PENDING,
    DISCOVERIES,
    ATLAS,
}

internal data class CabinetHighlight(
    val key: String,
    val kind: DiscoveryKind,
    val refId: String,
    val tier: String?,
    val present: Boolean,
)

internal object ConfirmedChangeRevealLogic {
    fun shouldPresent(change: ConfirmedChangeDto): Boolean =
        change.accepted > 0 || change.pending > 0 || change.skipped > 0 || change.duplicate > 0 ||
            change.attribution == DiscoveryAttribution.UNAVAILABLE

    fun nextAction(change: ConfirmedChangeDto): ConfirmedChangeNextAction = when {
        change.pending > 0 -> ConfirmedChangeNextAction.PENDING
        change.attribution == DiscoveryAttribution.AVAILABLE && change.totalDiscoveries > 0 ->
            ConfirmedChangeNextAction.DISCOVERIES
        else -> ConfirmedChangeNextAction.ATLAS
    }

    fun firstStamp(change: ConfirmedChangeDto): Boolean =
        change.attribution == DiscoveryAttribution.AVAILABLE &&
            change.discoveries.any { it.kind == DiscoveryKind.FIRST_ITEM }

    fun sessionKeys(change: ConfirmedChangeDto): List<String> {
        if (change.attribution != DiscoveryAttribution.AVAILABLE) return emptyList()
        return change.discoveries.map { it.key }.distinct()
    }

    fun overflow(change: ConfirmedChangeDto): Boolean =
        change.attribution == DiscoveryAttribution.AVAILABLE && change.totalDiscoveries > BATCH_REVIEW_KEY_LIMIT

    fun trophyUnlockKeys(change: ConfirmedChangeDto): Set<String> =
        change.discoveries.mapNotNull { discovery ->
            if (discovery.kind != DiscoveryKind.TROPHY_TIER) return@mapNotNull null
            val tier = discovery.tier ?: return@mapNotNull null
            "${discovery.refId}:$tier"
        }.toSet()

    fun revalidate(
        keys: List<String>,
        families: List<AchievementFamilyDto>,
        completedSetIds: Set<String>,
        collectedEntityIds: Set<String>,
        firstStampStillValid: Boolean,
    ): List<CabinetHighlight> {
        val seen = linkedSetOf<String>()
        return keys.mapNotNull { key ->
            if (!seen.add(key)) return@mapNotNull null
            val parsed = parseKey(key) ?: return@mapNotNull CabinetHighlight(key, DiscoveryKind.NEW_ENTITY, key, null, false)
            val present = when (parsed.kind) {
                DiscoveryKind.FIRST_ITEM -> firstStampStillValid
                DiscoveryKind.TROPHY_TIER -> trophyPresent(families, parsed.refId, parsed.tier)
                DiscoveryKind.SET_COMPLETED -> parsed.refId in completedSetIds
                DiscoveryKind.NEW_ENTITY -> parsed.refId in collectedEntityIds
            }
            CabinetHighlight(key, parsed.kind, parsed.refId, parsed.tier, present)
        }
    }

    fun firstStampFamilyId(families: List<AchievementFamilyDto>): String? =
        families.firstOrNull { it.familyId == ConfirmedChangeDiff.FIRST_STAMP_REF_ID }?.familyId

    fun firstStampFallbackHighlight(highlights: List<CabinetHighlight>): CabinetHighlight? =
        highlights.firstOrNull { it.present && it.kind == DiscoveryKind.TROPHY_TIER }
            ?: highlights.firstOrNull { it.present && it.kind == DiscoveryKind.SET_COMPLETED }
            ?: highlights.firstOrNull { it.present && it.kind == DiscoveryKind.NEW_ENTITY }

    fun parseKey(key: String): DiscoveryDto? {
        val parts = key.split(':')
        if (parts.size !in 2..3) return null
        val kind = DiscoveryKind.entries.firstOrNull { it.name == parts[0] } ?: return null
        val refId = parts[1].takeIf { it.isNotBlank() } ?: return null
        val tier = parts.getOrNull(2)
        if (kind == DiscoveryKind.TROPHY_TIER && (tier == null || RarityTier.entries.none { it.name == tier })) return null
        if (kind != DiscoveryKind.TROPHY_TIER && tier != null) return null
        return DiscoveryDto(key = key, kind = kind, refId = refId, tier = tier)
    }

    private fun trophyPresent(families: List<AchievementFamilyDto>, familyId: String, tierName: String?): Boolean {
        val family = families.firstOrNull { it.familyId == familyId && it.resolved } ?: return false
        val tier = family.tiers.firstOrNull { it.tier.name == tierName } ?: return false
        return tier.unlocked
    }
}
