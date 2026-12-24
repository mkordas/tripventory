package io.tripventory.shared.api

import io.tripventory.shared.domain.RarityTier
import kotlinx.serialization.Serializable

/** `GET /api/v1/achievements` (TV-241): Explorer progress, `TP` and every Achievement family with its tier evidence. */
@Serializable
data class AchievementsDto(
    val totalTp: TpScoreDto = TpScoreDto(),
    /** Null until the owner defines the Explorer Rank rule; the screen then shows `TP` only. */
    val explorerRank: String? = null,
    val families: List<AchievementFamilyDto> = emptyList(),
)

@Serializable
data class TpScoreDto(val entityTp: Int = 0, val trophyTp: Int = 0, val total: Int = 0)

@Serializable
data class AchievementFamilyDto(
    val familyId: String,
    val titleKey: String,
    val setId: String,
    /** False when the backend has no membership source for this family yet: its progress is unknown, not zero. */
    val resolved: Boolean = false,
    val collected: Int? = null,
    val total: Int? = null,
    val highest: RarityTier? = null,
    val next: RarityTier? = null,
    val tiers: List<AchievementTierDto> = emptyList(),
    /** Best qualifying calendar year, only for period-based milestones. */
    val periodYear: Int? = null,
)

@Serializable
data class AchievementTierDto(
    val tier: RarityTier,
    val threshold: Int,
    val unlocked: Boolean = false,
    val evidenceIds: List<String> = emptyList(),
    /** Artwork for the first evidence members, bounded for the Trophy Card strip. */
    val evidenceArt: List<AchievementEvidenceArtDto> = emptyList()
)

@Serializable
data class AchievementEvidenceArtDto(
    val id: String,
    val name: String? = null,
    val artKey: String? = null,
    val categoryCode: String? = null
)
