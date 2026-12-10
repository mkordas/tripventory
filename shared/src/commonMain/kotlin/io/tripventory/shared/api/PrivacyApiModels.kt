package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Granular privacy scopes governed by OD-07 (100% fail-closed `ONLY_ME` defaults).
 */
@Serializable
enum class PrivacyScopeDto {
    WRAPPED_SUMMARY,
    TROPHY_CABINET,
    PROFILE_SUMMARY,
    FLIGHTS_AND_ROUTES,
    TRIPS_AND_TRACKS;

    /** Only aggregate summary scopes may ever issue redacted snapshot share links. */
    val supportsRedactedSnapshotLinks: Boolean
        get() = this == WRAPPED_SUMMARY || this == TROPHY_CABINET
}

/**
 * Visibility level for a privacy scope. Always defaults to [ONLY_ME].
 */
@Serializable
enum class PrivacyVisibilityDto {
    ONLY_ME,
    SHARE_LINK_SNAPSHOT
}

@Serializable
data class PrivacyScopeSettingDto(
    val scope: PrivacyScopeDto,
    val visibility: PrivacyVisibilityDto,
    val shareLinkEligible: Boolean,
    val updatedAt: String? = null
)

@Serializable
data class RedactedSnapshotItemDto(
    val id: String,
    val scope: PrivacyScopeDto,
    val tokenPrefix: String,
    val title: String,
    val periodYear: Int? = null,
    val createdAt: String,
    val expiresAt: String? = null,
    val revokedAt: String? = null
)

@Serializable
data class PrivacySettingsResponseDto(
    val defaultVisibility: PrivacyVisibilityDto = PrivacyVisibilityDto.ONLY_ME,
    val scopes: List<PrivacyScopeSettingDto>,
    val activeSnapshots: List<RedactedSnapshotItemDto>
)

@Serializable
data class UpdatePrivacyScopeRequestDto(
    val visibility: PrivacyVisibilityDto
)

@Serializable
data class CreateRedactedSnapshotRequestDto(
    val scope: PrivacyScopeDto,
    val year: Int? = null,
    val title: String? = null,
    val expiresInDays: Int? = null
)

@Serializable
data class CreatedRedactedSnapshotDto(
    val snapshot: RedactedSnapshotItemDto,
    val shareToken: String,
    val sharePath: String
)

/**
 * Pre-aggregated Wrapped summary figures only: zero flight rows, booking codes,
 * exact timestamps, or GPS coordinates.
 */
@Serializable
data class WrappedSnapshotSummaryDto(
    val year: Int? = null,
    val visitedCountries: Int,
    val totalCountries: Int,
    val worldPercent: Double,
    val flights: Int,
    val distanceKm: Long,
    val airports: Int,
    val hoursInAir: Long,
    val airlines: Int,
    val totalTp: Int? = null
)

@Serializable
data class TrophyFamilySnapshotDto(
    val familyId: String,
    val collected: Int,
    val total: Int? = null,
    val highestTier: String? = null
)

/**
 * Pre-aggregated Trophy Cabinet summary figures only: zero evidence IDs, timestamps,
 * or underlying activity rows.
 */
@Serializable
data class TrophySnapshotSummaryDto(
    val totalTp: Int,
    val entityTp: Int,
    val trophyBonusTp: Int,
    val unlockedTrophyCount: Int,
    val families: List<TrophyFamilySnapshotDto>
)

/**
 * Public payload returned for a valid, unrevoked redacted snapshot token.
 * Contains pre-aggregated summary figures only.
 */
@Serializable
data class PublicRedactedSnapshotDto(
    val scope: PrivacyScopeDto,
    val title: String,
    val periodYear: Int? = null,
    val generatedDate: String,
    val wrappedSummary: WrappedSnapshotSummaryDto? = null,
    val trophySummary: TrophySnapshotSummaryDto? = null
)

object PrivacySnapshotCodec {
    private val json = kotlinx.serialization.json.Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    fun encodePublicSnapshot(snapshot: PublicRedactedSnapshotDto): String =
        json.encodeToString(PublicRedactedSnapshotDto.serializer(), snapshot)

    fun decodePublicSnapshot(rawJson: String): PublicRedactedSnapshotDto =
        json.decodeFromString(PublicRedactedSnapshotDto.serializer(), rawJson)
}
