package io.tripventory.sights.domain

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

data class AttractionAchievementKey(val parentGeoEntityId: UUID, val slug: String)

data class AchievementObservation(
    val observedOn: LocalDate? = null,
    val observedTerritoryId: UUID? = null,
    val observedElevationMeters: Int? = null,
)

data class AchievementConfirmation(
    val id: UUID,
    val confirmedAt: Instant,
    val observation: AchievementObservation,
)

data class AttractionAchievement(
    val slug: String,
    val title: String,
    val criterion: String,
    /** `COMMON`..`MYTHIC`: how hard and how important the milestone is; the fixed weight of one tier is [tp]. */
    val tier: String,
    val tp: Int,
    val confirmation: AchievementConfirmation?,
)
