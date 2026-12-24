package io.tripventory.shared.domain.story

import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.serialization.Serializable

/**
 * Honest calendar precision for visits, journeys, and legs (OD-63).
 * Never fabricates 1 January, first-of-month, 12:00, current year, or a duration.
 */
@Serializable
enum class TimePrecision {
    EXACT_DAY,
    DATE_RANGE,
    MONTH,
    MONTH_RANGE,
    YEAR,
    YEAR_RANGE,
    SEASON,
    DECADE,
    APPROXIMATE,
    OPEN_ENDED,
    UNKNOWN;

    /** True when the range represents an exact single-day or exact-span fact rather than an uncertain window. */
    val isCoarse: Boolean
        get() = this != EXACT_DAY && this != DATE_RANGE
}

/**
 * Distinguishes staying for an entire span ("stayed July–September") from occurring sometime inside a window
 * ("visited sometime between July and September").
 */
@Serializable
enum class TimeSemantics {
    POINT,
    DURATION,
    WINDOW,
    UNSPECIFIED
}

@Serializable
enum class Season {
    SPRING,
    SUMMER,
    AUTUMN,
    WINTER
}

@Serializable
enum class Hemisphere {
    NORTHERN,
    SOUTHERN
}

/** Optional metadata kept alongside nullable [startsOn]/[endsOn] without inventing missing calendar parts. */
@Serializable
data class TimeMeta(
    val season: Season? = null,
    val hemisphere: Hemisphere? = null,
    val decade: Int? = null,
    val ageYears: Int? = null,
    val openEndDirection: String? = null, // "BEFORE" | "AFTER"
    val rawExpression: String? = null,
    val resolutionNote: String? = null,
    val approximate: Boolean = false
)

/**
 * A validated temporal specification whose [startsOn]/[endsOn] are only populated when defensible.
 * [semantics] is always preserved so analytics never treat a WINDOW as a stay duration.
 */
@Serializable
data class StoryTimeSpec(
    val precision: TimePrecision,
    val semantics: TimeSemantics = defaultSemantics(precision),
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val meta: TimeMeta? = null
) {
    init {
        if (precision == TimePrecision.UNKNOWN) {
            require(startsOn == null && endsOn == null) { "UNKNOWN precision must not carry start or end dates" }
        }
        if (startsOn != null && endsOn != null) {
            require(startsOn <= endsOn) { "Start date must not be after end date" }
        }
        if (precision == TimePrecision.EXACT_DAY && startsOn != null && endsOn != null) {
            require(startsOn == endsOn) { "EXACT_DAY requires identical start and end dates" }
        }
    }

    /** True if this interval is an uncertain window that must not trigger strict timeline overlap conflicts. */
    val isUncertainWindow: Boolean
        get() = semantics == TimeSemantics.WINDOW || precision.isCoarse

    /** True when the range spans more than one calendar year and must not be assigned to one Wrapped year. */
    val spansMultipleYears: Boolean
        get() = startsOn != null && endsOn != null && startsOn.year != endsOn.year

    /** True when a duration in days is genuinely known (never for WINDOW or coarse precision). */
    val hasKnownDuration: Boolean
        get() = semantics == TimeSemantics.DURATION &&
            (precision == TimePrecision.EXACT_DAY || precision == TimePrecision.DATE_RANGE) &&
            startsOn != null && endsOn != null

    companion object {
        fun defaultSemantics(precision: TimePrecision): TimeSemantics = when (precision) {
            TimePrecision.EXACT_DAY -> TimeSemantics.POINT
            TimePrecision.DATE_RANGE -> TimeSemantics.DURATION
            TimePrecision.UNKNOWN -> TimeSemantics.UNSPECIFIED
            else -> TimeSemantics.WINDOW
        }

        fun unknown(rawExpression: String? = null, note: String? = null): StoryTimeSpec = StoryTimeSpec(
            precision = TimePrecision.UNKNOWN,
            semantics = TimeSemantics.UNSPECIFIED,
            meta = if (rawExpression != null || note != null) TimeMeta(rawExpression = rawExpression, resolutionNote = note) else null
        )

        fun month(year: Int, month: Int): StoryTimeSpec {
            val ym = YearMonth(year, month)
            return StoryTimeSpec(
                precision = TimePrecision.MONTH,
                semantics = TimeSemantics.WINDOW,
                startsOn = LocalDate(year, month, 1),
                endsOn = LocalDate(year, month, ym.lastDay.day)
            )
        }

        fun monthRange(startYear: Int, startMonth: Int, endYear: Int, endMonth: Int, semantics: TimeSemantics = TimeSemantics.WINDOW): StoryTimeSpec {
            val start = LocalDate(startYear, startMonth, 1)
            val endYm = YearMonth(endYear, endMonth)
            val end = LocalDate(endYear, endMonth, endYm.lastDay.day)
            return StoryTimeSpec(
                precision = TimePrecision.MONTH_RANGE,
                semantics = semantics,
                startsOn = start,
                endsOn = end
            )
        }

        fun year(year: Int, semantics: TimeSemantics = TimeSemantics.WINDOW): StoryTimeSpec = StoryTimeSpec(
            precision = TimePrecision.YEAR,
            semantics = semantics,
            startsOn = LocalDate(year, 1, 1),
            endsOn = LocalDate(year, 12, 31)
        )

        fun yearRange(startYear: Int, endYear: Int, rawExpression: String? = null, note: String? = null, ageYears: Int? = null): StoryTimeSpec {
            require(startYear <= endYear) { "Start year must not be after end year" }
            return StoryTimeSpec(
                precision = TimePrecision.YEAR_RANGE,
                semantics = TimeSemantics.WINDOW,
                startsOn = LocalDate(startYear, 1, 1),
                endsOn = LocalDate(endYear, 12, 31),
                meta = if (rawExpression != null || note != null || ageYears != null) {
                    TimeMeta(rawExpression = rawExpression, resolutionNote = note, ageYears = ageYears)
                } else null
            )
        }

        fun decade(startYear: Int, rawExpression: String? = null): StoryTimeSpec {
            val base = (startYear / 10) * 10
            return StoryTimeSpec(
                precision = TimePrecision.DECADE,
                semantics = TimeSemantics.WINDOW,
                startsOn = LocalDate(base, 1, 1),
                endsOn = LocalDate(base + 9, 12, 31),
                meta = TimeMeta(decade = base, rawExpression = rawExpression)
            )
        }
    }
}
