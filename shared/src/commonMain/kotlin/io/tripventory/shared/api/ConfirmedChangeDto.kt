package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Opt-in mutation result (`?view=result`): what this confirmation accepted plus the bounded discovery list
 * (TV-392 wire; TV-331 capture). [discoveries] is capped at 100; [totalDiscoveries] is the exact distinct
 * count before that cap. [attribution] [DiscoveryAttribution.UNAVAILABLE] never fabricates discoveries.
 */
@Serializable
data class ConfirmedChangeDto(
    val accepted: Int = 0,
    val skipped: Int = 0,
    val duplicate: Int = 0,
    val pending: Int = 0,
    val discoveries: List<DiscoveryDto> = emptyList(),
    val totalDiscoveries: Int = 0,
    val attribution: DiscoveryAttribution = DiscoveryAttribution.AVAILABLE,
)

@Serializable
enum class DiscoveryAttribution {
    AVAILABLE,
    UNAVAILABLE,
}

@Serializable
enum class DiscoveryKind {
    FIRST_ITEM,
    NEW_ENTITY,
    SET_COMPLETED,
    TROPHY_TIER,
}

/**
 * One discovery key for the reveal and session highlight list.
 * [key] is always `kind:refId` or `kind:refId:tier` (trophy tiers).
 */
@Serializable
data class DiscoveryDto(
    val key: String,
    val kind: DiscoveryKind,
    val refId: String,
    /** `RarityTier.name` when [kind] is [DiscoveryKind.TROPHY_TIER]; otherwise null. */
    val tier: String? = null,
)
