package io.tripventory.compose.imports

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
    val status: io.tripventory.shared.api.DiscoveryReviewStatus = if (present) io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT else io.tripventory.shared.api.DiscoveryReviewStatus.ABSENT,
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

    fun trophyUnlockKeys(change: ConfirmedChangeDto): Set<String> {
        if (change.attribution != DiscoveryAttribution.AVAILABLE) return emptySet()
        return (change.trophyToastSuppressionKeys + change.discoveries.mapNotNull { discovery ->
            if (discovery.kind != DiscoveryKind.TROPHY_TIER) null
            else discovery.tier?.let { "${discovery.refId}:$it" }
        }).toSet()
    }

    fun authoritativeHighlights(keys: List<String>, statuses: Map<String, io.tripventory.shared.api.DiscoveryReviewStatus>): List<CabinetHighlight> =
        keys.distinct().take(BATCH_REVIEW_KEY_LIMIT).mapNotNull { key ->
            val item = parseKey(key) ?: return@mapNotNull null
            val status = statuses[key] ?: io.tripventory.shared.api.DiscoveryReviewStatus.UNKNOWN
            CabinetHighlight(key, item.kind, item.refId, item.tier,
                status == io.tripventory.shared.api.DiscoveryReviewStatus.PRESENT, status)
        }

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
}
