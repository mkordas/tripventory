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
    /** Client-side offline metadata for localized checklist labels. */
    val checklistLanguage: String? = null,
)

@Serializable
data class TpScoreDto(val entityTp: Int = 0, val trophyTp: Int = 0, val total: Int = 0)

@Serializable
data class AchievementMemberDto(val code: String, val label: String, val collected: Boolean, val entityId: String? = null)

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
    /** January through December across all years. Null when flight history is unavailable or inapplicable. */
    val monthlyFlights: List<Int>? = null,
    /** Complete, bounded edition only. Empty for open-ended goals or older responses. */
    val checklist: List<AchievementMemberDto> = emptyList(),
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

/** `POST /api/v1/achievements/place-impact`: a private, non-cacheable what-if for up to 20 places. */
@Serializable
data class PlaceImpactRequestDto(
    val places: List<PlaceImpactPlaceRequestDto>
)

@Serializable
data class PlaceImpactPlaceRequestDto(
    val placeId: String,
    val countryGeoEntityIds: List<String>? = null
)

@Serializable
data class PlaceImpactDto(
    val places: List<PlaceImpactPlaceDto>,
    val travelPoints: PlaceImpactTravelPointsDto,
    val setProgress: List<PlaceImpactSetProgressDto>,
    val newlyUnlockedTrophyTiers: List<PlaceImpactTrophyTierDto>,
    val unavailableFamilyIds: List<String>
)

@Serializable
data class PlaceImpactPlaceDto(
    val placeId: String,
    val alreadyBeen: Boolean,
    val availableCountrySideIds: List<String>,
    val selectedCountrySideIds: List<String>,
    val requiresCountrySide: Boolean
)

@Serializable
data class PlaceImpactTravelPointsDto(
    val beforeTotal: Int,
    val afterTotal: Int,
    val entityDelta: Int?,
    val trophyDelta: Int?,
    val totalDelta: Int?,
    val resolved: Boolean
)

@Serializable
data class PlaceImpactSetProgressDto(
    val collectionId: String,
    val systemCode: String? = null,
    val editionToken: Long,
    val beforeCollected: Int,
    val afterCollected: Int,
    val total: Int? = null
)

@Serializable
data class PlaceImpactTrophyTierDto(
    val familyId: String,
    val titleKey: String,
    val tier: String
)
