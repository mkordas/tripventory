package io.tripventory.shared.domain.story

import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.YearMonth
import kotlinx.datetime.plus

/** Minimal birth context kept strictly on the server and never sent verbatim to an LLM (OD-60). */
data class BirthContext(
    val birthYear: Int? = null,
    val birthDate: LocalDate? = null
) {
    init {
        if (birthYear != null && birthDate != null) {
            require(birthYear == birthDate.year) { "Birth year must match birth date year" }
        }
    }

    val effectiveYear: Int? get() = birthDate?.year ?: birthYear
    val isKnown: Boolean get() = effectiveYear != null
}

data class ResolvedDateResult(
    val spec: StoryTimeSpec,
    val needsBirthYear: Boolean = false
)

/**
 * Pure deterministic resolver for age-based and relative travel-story expressions (§9, OD-60, OD-63).
 * Runs entirely in local code — never delegated to the AI model.
 */
object StoryDateResolver {

    /**
     * Resolves "when I was [age]" using the user's [birthContext].
     * - Full birth date -> birthday-to-day-before-next-birthday DATE_RANGE (WINDOW).
     * - Birth year only -> two-calendar-year YEAR_RANGE (WINDOW), e.g., 1984 + 18 -> 2002..2003.
     * - Missing -> UNKNOWN with needsBirthYear = true.
     */
    fun resolveAge(age: Int, birthContext: BirthContext?, rawExpression: String? = null): ResolvedDateResult {
        require(age in 0..130) { "Age must be realistic (0..130)" }
        val raw = rawExpression ?: "when I was $age"
        if (birthContext == null || !birthContext.isKnown) {
            return ResolvedDateResult(
                spec = StoryTimeSpec(
                    precision = TimePrecision.UNKNOWN,
                    semantics = TimeSemantics.UNSPECIFIED,
                    meta = TimeMeta(ageYears = age, rawExpression = raw, resolutionNote = "NEEDS_BIRTH_YEAR")
                ),
                needsBirthYear = true
            )
        }
        val birthDate = birthContext.birthDate
        if (birthDate != null) {
            val start = birthdayInYear(birthDate, birthDate.year + age)
            val nextBirthday = birthdayInYear(birthDate, birthDate.year + age + 1)
            val end = nextBirthday.plus(DatePeriod(days = -1))
            val note = if (isLeapDay(birthDate) && !isLeapYear(birthDate.year + age)) {
                "Leap-day birthday fell in a non-leap year; range starts on Feb 28"
            } else null
            return ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.DATE_RANGE,
                    semantics = TimeSemantics.WINDOW,
                    startsOn = start,
                    endsOn = end,
                    meta = TimeMeta(ageYears = age, rawExpression = raw, resolutionNote = note)
                )
            )
        }
        val birthYear = birthContext.birthYear!!
        val startYear = birthYear + age
        val endYear = birthYear + age + 1
        return ResolvedDateResult(
            StoryTimeSpec.yearRange(
                startYear = startYear,
                endYear = endYear,
                rawExpression = raw,
                note = "Resolved from birth year $birthYear (exact birthday unknown)",
                ageYears = age
            )
        )
    }

    /**
     * Resolves "on my [age]th birthday". Handles Feb 29 birthdays in non-leap years as a 2-day window (Feb 28–Mar 1)
     * rather than throwing or fabricating a nonexistent date.
     */
    fun resolveBirthday(age: Int, birthContext: BirthContext?, rawExpression: String? = null): ResolvedDateResult {
        require(age in 0..130) { "Age must be realistic (0..130)" }
        val raw = rawExpression ?: "on my ${age}th birthday"
        if (birthContext == null || !birthContext.isKnown) {
            return ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.UNKNOWN,
                    semantics = TimeSemantics.UNSPECIFIED,
                    meta = TimeMeta(ageYears = age, rawExpression = raw, resolutionNote = "NEEDS_BIRTH_YEAR")
                ),
                needsBirthYear = true
            )
        }
        val birthDate = birthContext.birthDate
        if (birthDate == null) {
            val year = birthContext.birthYear!! + age
            return ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.YEAR,
                    semantics = TimeSemantics.WINDOW,
                    startsOn = LocalDate(year, 1, 1),
                    endsOn = LocalDate(year, 12, 31),
                    meta = TimeMeta(ageYears = age, rawExpression = raw, resolutionNote = "Exact birthday unknown")
                )
            )
        }
        val targetYear = birthDate.year + age
        return if (isLeapDay(birthDate) && !isLeapYear(targetYear)) {
            ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.APPROXIMATE,
                    semantics = TimeSemantics.WINDOW,
                    startsOn = LocalDate(targetYear, 2, 28),
                    endsOn = LocalDate(targetYear, 3, 1),
                    meta = TimeMeta(
                        ageYears = age,
                        rawExpression = raw,
                        approximate = true,
                        resolutionNote = "Born Feb 29; $targetYear is not a leap year"
                    )
                )
            )
        } else {
            val day = LocalDate(targetYear, birthDate.monthNumber, birthDate.dayOfMonth)
            ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.EXACT_DAY,
                    semantics = TimeSemantics.POINT,
                    startsOn = day,
                    endsOn = day,
                    meta = TimeMeta(ageYears = age, rawExpression = raw)
                )
            )
        }
    }

    /** Resolves "before I was [age]" or "after I was [age]" as an honest OPEN_ENDED span. */
    fun resolveRelativeAgeBound(age: Int, direction: String, birthContext: BirthContext?, rawExpression: String? = null): ResolvedDateResult {
        val dir = direction.uppercase()
        require(dir == "BEFORE" || dir == "AFTER") { "Direction must be BEFORE or AFTER" }
        val raw = rawExpression ?: "${dir.lowercase()} age $age"
        if (birthContext == null || !birthContext.isKnown) {
            return ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.UNKNOWN,
                    semantics = TimeSemantics.UNSPECIFIED,
                    meta = TimeMeta(ageYears = age, openEndDirection = dir, rawExpression = raw, resolutionNote = "NEEDS_BIRTH_YEAR")
                ),
                needsBirthYear = true
            )
        }
        val birthDate = birthContext.birthDate
        val anchorDate = if (birthDate != null) {
            birthdayInYear(birthDate, birthDate.year + age)
        } else {
            LocalDate(birthContext.birthYear!! + age, if (dir == "BEFORE") 12 else 1, if (dir == "BEFORE") 31 else 1)
        }
        return if (dir == "BEFORE") {
            ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.OPEN_ENDED,
                    semantics = TimeSemantics.WINDOW,
                    startsOn = birthDate ?: LocalDate(birthContext.birthYear!!, 1, 1),
                    endsOn = anchorDate,
                    meta = TimeMeta(ageYears = age, openEndDirection = "BEFORE", rawExpression = raw)
                )
            )
        } else {
            ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.OPEN_ENDED,
                    semantics = TimeSemantics.WINDOW,
                    startsOn = anchorDate,
                    endsOn = null,
                    meta = TimeMeta(ageYears = age, openEndDirection = "AFTER", rawExpression = raw)
                )
            )
        }
    }

    /** "as a child": deliberately never uses stereotyped school years; stays approximate/unresolved. */
    fun resolveChildhood(birthContext: BirthContext?, rawExpression: String? = "as a child"): ResolvedDateResult {
        val raw = rawExpression ?: "as a child"
        if (birthContext == null || !birthContext.isKnown) {
            return ResolvedDateResult(
                StoryTimeSpec(
                    precision = TimePrecision.UNKNOWN,
                    semantics = TimeSemantics.UNSPECIFIED,
                    meta = TimeMeta(rawExpression = raw, approximate = true, resolutionNote = "NEEDS_BIRTH_YEAR")
                ),
                needsBirthYear = true
            )
        }
        return ResolvedDateResult(
            StoryTimeSpec(
                precision = TimePrecision.APPROXIMATE,
                semantics = TimeSemantics.WINDOW,
                startsOn = birthContext.birthDate ?: LocalDate(birthContext.birthYear!!, 1, 1),
                endsOn = LocalDate(birthContext.effectiveYear!! + 12, 12, 31),
                meta = TimeMeta(rawExpression = raw, approximate = true, resolutionNote = "Childhood window (approximate)")
            )
        )
    }

    /**
     * Resolves a season respecting hemisphere. Cross-year seasons (Northern winter, Southern summer)
     * run from Dec 1 of [year] to end of Feb of [year + 1].
     */
    fun resolveSeason(
        year: Int,
        season: Season,
        hemisphere: Hemisphere = Hemisphere.NORTHERN,
        rawExpression: String? = null
    ): StoryTimeSpec {
        val meteorological = if (hemisphere == Hemisphere.NORTHERN) season else when (season) {
            Season.SPRING -> Season.AUTUMN
            Season.SUMMER -> Season.WINTER
            Season.AUTUMN -> Season.SPRING
            Season.WINTER -> Season.SUMMER
        }
        val (start, end) = when (meteorological) {
            Season.SPRING -> LocalDate(year, 3, 1) to LocalDate(year, 5, 31)
            Season.SUMMER -> LocalDate(year, 6, 1) to LocalDate(year, 8, 31)
            Season.AUTUMN -> LocalDate(year, 9, 1) to LocalDate(year, 11, 30)
            Season.WINTER -> {
                val febEnd = YearMonth(year + 1, 2).lastDay.dayOfMonth
                LocalDate(year, 12, 1) to LocalDate(year + 1, 2, febEnd)
            }
        }
        return StoryTimeSpec(
            precision = TimePrecision.SEASON,
            semantics = TimeSemantics.WINDOW,
            startsOn = start,
            endsOn = end,
            meta = TimeMeta(season = season, hemisphere = hemisphere, rawExpression = rawExpression)
        )
    }

    /** "the next summer" relative to an anchor year and optional hemisphere. */
    fun resolveNextSeason(anchorYear: Int, season: Season, hemisphere: Hemisphere = Hemisphere.NORTHERN, rawExpression: String? = null): StoryTimeSpec =
        resolveSeason(anchorYear + 1, season, hemisphere, rawExpression ?: "next ${season.name.lowercase()}")

    fun isLeapYear(year: Int): Boolean = (year % 4 == 0 && year % 100 != 0) || (year % 400 == 0)

    private fun isLeapDay(date: LocalDate): Boolean = date.monthNumber == 2 && date.dayOfMonth == 29

    private fun birthdayInYear(birthDate: LocalDate, year: Int): LocalDate =
        if (isLeapDay(birthDate) && !isLeapYear(year)) LocalDate(year, 2, 28)
        else LocalDate(year, birthDate.monthNumber, birthDate.dayOfMonth)
}
