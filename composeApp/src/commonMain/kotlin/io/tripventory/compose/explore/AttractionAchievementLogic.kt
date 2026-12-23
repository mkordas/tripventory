package io.tripventory.compose.explore

import io.tripventory.shared.api.AchievementObservationDto
import io.tripventory.shared.api.AttractionAchievementDto
import io.tripventory.shared.api.ExperienceFactorCode
import io.tripventory.shared.api.ExperienceFactorDto
import io.tripventory.shared.api.ExperienceGuideDto
import io.tripventory.shared.api.FactorPolarity
import io.tripventory.shared.api.FactorSeverity
import kotlinx.datetime.LocalDate

private val ACHIEVEMENT_PREP_FACTORS = setOf(
    ExperienceFactorCode.RESERVATION_DEMAND,
    ExperienceFactorCode.TIME_LIMIT_INSIDE,
    ExperienceFactorCode.PHYSICAL_DEMAND,
    ExperienceFactorCode.ALTITUDE_EXPOSURE,
    ExperienceFactorCode.GUIDE_POLICY,
    ExperienceFactorCode.GUIDE_REQUIRED,
    ExperienceFactorCode.RENOVATION_CLOSURE,
)

/**
 * Returns the highest-impact fresh visit-condition factor relevant to preparing for attraction achievements,
 * or null when [guide] is null, has no fresh qualifying factor, or only has `ENHANCES` / low-moderate factors.
 */
internal fun achievementPrepFactor(guide: ExperienceGuideDto?): ExperienceFactorDto? =
    guide?.freshFactors()?.firstOrNull { factor ->
        factor.code in ACHIEVEMENT_PREP_FACTORS &&
            factor.polarity != FactorPolarity.ENHANCES &&
            (factor.severity == FactorSeverity.HIGH || factor.severity == FactorSeverity.CRITICAL)
    }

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
