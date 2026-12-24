package io.tripventory.story.application

import io.tripventory.intelligence.application.ExtractedTimeCue
import io.tripventory.shared.api.StoryTimeDto
import io.tripventory.shared.domain.story.BirthContext
import io.tripventory.shared.domain.story.Hemisphere
import io.tripventory.shared.domain.story.ResolvedDateResult
import io.tripventory.shared.domain.story.Season
import io.tripventory.shared.domain.story.StoryDateResolver
import io.tripventory.shared.domain.story.StoryTimeSpec
import io.tripventory.shared.domain.story.TimeSemantics
import java.time.LocalDate

/**
 * Pure deterministic time-cue resolution and validation helpers extracted from
 * [StoryReconstructionService] so invalid LLM-emitted cues degrade gracefully to `UNKNOWN`
 * (and record an entry in `unresolvedMentions`) instead of throwing HTTP 400.
 */
internal object StoryTimeResolutionSupport {
    private val MONTH_ONLY = Regex("\\d{4}-\\d{2}")
    private val YEAR_ONLY = Regex("\\d{4}")
    private val FULL_DATE = Regex("\\d{4}-\\d{2}-\\d{2}")

    fun resolveTime(
        cue: ExtractedTimeCue?,
        birth: BirthContext?,
        hemisphereHint: String?,
        unresolved: MutableList<String>? = null
    ): StoryTimeDto {
        if (cue == null) return StoryTimeDto()
        if (cue.isChildhood) {
            return StoryDateResolver.resolveChildhood(birth, cue.rawExpression).toDto()
        }
        if (cue.ageYears != null) {
            if (cue.ageYears !in 0..130) {
                unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: "age ${cue.ageYears}")
                return unknown(cue)
            }
            val res = when {
                cue.isBirthday -> StoryDateResolver.resolveBirthday(cue.ageYears, birth, cue.rawExpression)
                cue.openEndDirection in setOf("BEFORE", "AFTER") ->
                    StoryDateResolver.resolveRelativeAgeBound(cue.ageYears, cue.openEndDirection!!, birth, cue.rawExpression)
                else -> StoryDateResolver.resolveAge(cue.ageYears, birth, cue.rawExpression)
            }
            return res.toDto()
        }
        if (cue.season != null && cue.relativeToAnchorYear != null) {
            val s = runCatching { Season.valueOf(cue.season) }.getOrNull()
            val h = runCatching { Hemisphere.valueOf(cue.hemisphere ?: hemisphereHint ?: "NORTHERN") }
                .getOrDefault(Hemisphere.NORTHERN)
            if (s != null) return StoryDateResolver.resolveNextSeason(cue.relativeToAnchorYear, s, h, cue.rawExpression).toDto(false)
        }
        val raw = cue.rawDate?.trim()
        if (raw != null && raw.contains("..")) {
            val (a, b) = raw.split("..", limit = 2).map(String::trim)
            if (MONTH_ONLY.matches(a) && MONTH_ONLY.matches(b)) {
                val (ay, am) = a.split("-").map(String::toInt)
                val (by, bm) = b.split("-").map(String::toInt)
                if (am !in 1..12 || bm !in 1..12 || ay > by || (ay == by && am > bm)) {
                    unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: raw)
                    return unknown(cue)
                }
                val sem = runCatching { TimeSemantics.valueOf(cue.semantics) }.getOrDefault(TimeSemantics.WINDOW)
                return StoryTimeSpec.monthRange(ay, am, by, bm, sem).toDto(false)
            }
            if (YEAR_ONLY.matches(a) && YEAR_ONLY.matches(b)) {
                val startYear = a.toInt()
                val endYear = b.toInt()
                if (startYear > endYear) {
                    unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: raw)
                    return unknown(cue)
                }
                return StoryTimeSpec.yearRange(startYear, endYear, cue.rawExpression).toDto(false)
            }
            unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: raw)
            return unknown(cue)
        }
        if (raw != null && FULL_DATE.matches(raw)) {
            if (runCatching { LocalDate.parse(raw) }.isFailure) {
                unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: raw)
                return unknown(cue)
            }
            return StoryTimeDto(precision = "EXACT_DAY", semantics = "POINT", startsOn = raw, endsOn = raw, rawExpression = cue.rawExpression)
        }
        if (raw != null && MONTH_ONLY.matches(raw)) {
            val (y, m) = raw.split("-").map(String::toInt)
            if (m !in 1..12) {
                unresolved?.add(cue.rawExpression?.takeIf { it.isNotBlank() } ?: raw)
                return unknown(cue)
            }
            return StoryTimeSpec.month(y, m).toDto(false)
        }
        if (raw != null && YEAR_ONLY.matches(raw)) {
            val y = raw.toInt()
            if (cue.season != null) {
                val s = runCatching { Season.valueOf(cue.season) }.getOrNull()
                val h = runCatching { Hemisphere.valueOf(cue.hemisphere ?: hemisphereHint ?: "NORTHERN") }
                    .getOrDefault(Hemisphere.NORTHERN)
                if (s != null) return StoryDateResolver.resolveSeason(y, s, h, cue.rawExpression).toDto(false)
            }
            return StoryTimeSpec.year(y).toDto(false)
        }
        if (cue.decade != null) {
            return StoryTimeSpec.decade(cue.decade, cue.rawExpression).toDto(false)
        }
        return unknown(cue)
    }

    fun reResolveAge(time: StoryTimeDto, birth: BirthContext?): StoryTimeDto {
        if (birth == null || !birth.isKnown) return time
        val age = time.ageYears
        if (age == null) {
            val raw = time.rawExpression?.lowercase().orEmpty()
            val isChildhood = time.needsBirthYear && (raw.contains("child") || raw.contains("dziec") || raw.contains("kind"))
            return if (isChildhood) StoryDateResolver.resolveChildhood(birth, time.rawExpression).toDto() else time
        }
        if (age !in 0..130) return StoryTimeDto(precision = "UNKNOWN", semantics = "UNSPECIFIED", rawExpression = time.rawExpression, approximate = time.approximate)
        val res = when {
            time.openEndDirection in setOf("BEFORE", "AFTER") ->
                StoryDateResolver.resolveRelativeAgeBound(age, time.openEndDirection!!, birth, time.rawExpression)
            time.rawExpression?.contains("birthday", ignoreCase = true) == true ->
                StoryDateResolver.resolveBirthday(age, birth, time.rawExpression)
            else -> StoryDateResolver.resolveAge(age, birth, time.rawExpression)
        }
        return res.toDto()
    }

    /**
     * Inherits a journey's occurrence WINDOW (never DURATION!) onto undated visits inside the journey.
     * Visiting Siena during a July–September Italy trip means "sometime within Jul–Sep", NOT a 3-month stay.
     */
    fun inheritJourneyWindow(visitTime: StoryTimeDto, journeyTime: StoryTimeDto): StoryTimeDto {
        val eligible = visitTime.precision == "UNKNOWN" || visitTime.inheritedFromJourney
        if (!eligible) return visitTime
        if (journeyTime.precision == "UNKNOWN") {
            return if (journeyTime.needsBirthYear) {
                visitTime.copy(needsBirthYear = true, rawExpression = journeyTime.rawExpression, inheritedFromJourney = true)
            } else visitTime
        }
        if (journeyTime.startsOn == null || journeyTime.endsOn == null) return visitTime
        return journeyTime.copy(
            semantics = "WINDOW",
            resolutionNote = "Sometime during journey window",
            inheritedFromJourney = true
        )
    }

    private fun unknown(cue: ExtractedTimeCue) = StoryTimeDto(
        precision = "UNKNOWN",
        semantics = "UNSPECIFIED",
        rawExpression = cue.rawExpression,
        approximate = cue.approximate
    )

    private fun ResolvedDateResult.toDto() = spec.toDto(needsBirthYear)

    private fun StoryTimeSpec.toDto(needsBirthYear: Boolean) = StoryTimeDto(
        precision = precision.name,
        semantics = semantics.name,
        startsOn = startsOn?.toString(),
        endsOn = endsOn?.toString(),
        season = meta?.season?.name,
        hemisphere = meta?.hemisphere?.name,
        decade = meta?.decade,
        ageYears = meta?.ageYears,
        openEndDirection = meta?.openEndDirection,
        rawExpression = meta?.rawExpression,
        resolutionNote = meta?.resolutionNote,
        approximate = meta?.approximate ?: false,
        needsBirthYear = needsBirthYear
    )
}
