package io.tripventory.compose.explore

import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import kotlinx.datetime.LocalDate

/** Elevation bounds shared with the curated catalogue and the backend check. */
internal const val MIN_OBSERVED_ELEVATION = -500
internal const val MAX_OBSERVED_ELEVATION = 9000

/** `confirmed / total` of the published checklist; kept apart from the attraction's own visited state. */
internal data class AchievementProgress(val confirmed: Int, val total: Int)

internal fun achievementProgress(items: List<AttractionAchievementDto>) =
    AchievementProgress(items.count { !it.archived && it.countsTowardProgress }, items.count { !it.archived })

/**
 * Turns the optional detail fields into an observation. Blank fields stay null (Tier E: nothing is guessed);
 * null result means a typed value is not a real date, a whole number in range, or is later than [today].
 */
internal fun buildObservation(date: String, elevation: String, territoryId: String?, today: LocalDate): AchievementObservationDto? {
    val day = date.trim()
    if (day.isNotEmpty()) {
        val parsed = parseIsoDate(day) ?: return null
        if (parsed > today) return null
    }
    val meters = elevation.trim()
    val parsedElevation = if (meters.isEmpty()) null else meters.toIntOrNull()?.takeIf { it in MIN_OBSERVED_ELEVATION..MAX_OBSERVED_ELEVATION } ?: return null
    return AchievementObservationDto(day.ifEmpty { null }, territoryId, parsedElevation)
}
