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
