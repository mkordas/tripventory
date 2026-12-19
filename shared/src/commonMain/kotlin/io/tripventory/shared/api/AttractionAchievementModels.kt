package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** What the user optionally recorded when confirming an attraction achievement (all fields are the user's own claim, Tier D). */
@Serializable
data class AchievementObservationDto(
    val observedOn: String? = null,
    val observedTerritoryId: String? = null,
    val observedElevationMeters: Int? = null,
)

@Serializable
data class AchievementConfirmationDto(val id: String, val observation: AchievementObservationDto = AchievementObservationDto())

/** `GET /api/v1/sights/{id}/achievements`: one published, manually confirmed milestone with its localized copy. */
@Serializable
data class AttractionAchievementDto(
    val slug: String,
    val title: String,
    val criterion: String,
    /** `COMMON`..`MYTHIC` difficulty/importance tier and the fixed TP it is worth. */
    val tier: String = "COMMON",
    val tp: Int = 0,
    /** Exact map point of the milestone; null when it has no single point. */
    val latitude: Double? = null,
    val longitude: Double? = null,
    val confirmation: AchievementConfirmationDto? = null,
    /** Only the caller's existing active confirmation is shown for an archived definition. */
    val archived: Boolean = false,
    val countsTowardProgress: Boolean = confirmation != null,
)

/** One site behind an observed-elevation record; [id] is the canonical attraction ID. */
@Serializable
data class AchievementElevationSiteDto(val id: String, val name: String)

/** The exact extreme in metres (negative and zero are real values), the distinct tied-site total and a bounded, stably ordered sample. */
@Serializable
data class AchievementElevationExtremeDto(val meters: Int, val siteCount: Int, val sites: List<AchievementElevationSiteDto>)

/**
 * `GET /api/v1/sights/achievement-elevations`: the caller's observed-elevation extremes from active confirmations only (Tier D).
 * Both null means the user has no observed elevation; a failed request is never represented here.
 */
@Serializable
data class AchievementElevationExtremaDto(
    val highest: AchievementElevationExtremeDto? = null,
    val lowest: AchievementElevationExtremeDto? = null,
)
