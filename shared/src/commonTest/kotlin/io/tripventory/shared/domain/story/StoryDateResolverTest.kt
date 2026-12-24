package io.tripventory.shared.domain.story

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StoryDateResolverTest {

    @Test
    fun `birth year only resolves age 18 to two-year window without inventing a day`() {
        val result = StoryDateResolver.resolveAge(18, BirthContext(birthYear = 1984))
        assertFalse(result.needsBirthYear)
        assertEquals(TimePrecision.YEAR_RANGE, result.spec.precision)
        assertEquals(TimeSemantics.WINDOW, result.spec.semantics)
        assertEquals(LocalDate(2002, 1, 1), result.spec.startsOn)
        assertEquals(LocalDate(2003, 12, 31), result.spec.endsOn)
        assertTrue(result.spec.isUncertainWindow)
        assertTrue(result.spec.spansMultipleYears)
        assertFalse(result.spec.hasKnownDuration)
    }

    @Test
    fun `full birth date resolves age 18 birthday to day before next birthday`() {
        val result = StoryDateResolver.resolveAge(18, BirthContext(birthDate = LocalDate(1984, 5, 10)))
        assertFalse(result.needsBirthYear)
        assertEquals(TimePrecision.DATE_RANGE, result.spec.precision)
        assertEquals(TimeSemantics.WINDOW, result.spec.semantics)
        assertEquals(LocalDate(2002, 5, 10), result.spec.startsOn)
        assertEquals(LocalDate(2003, 5, 9), result.spec.endsOn)
        assertFalse(result.spec.hasKnownDuration)
    }

    @Test
    fun `leap day birthday in non-leap year resolves gracefully without throwing`() {
        val leapBirth = BirthContext(birthDate = LocalDate(1984, 2, 29))
        val birthday18 = StoryDateResolver.resolveBirthday(18, leapBirth)
        assertEquals(TimePrecision.APPROXIMATE, birthday18.spec.precision)
        assertEquals(LocalDate(2002, 2, 28), birthday18.spec.startsOn)
        assertEquals(LocalDate(2002, 3, 1), birthday18.spec.endsOn)

        val leapBirthday20 = StoryDateResolver.resolveBirthday(20, leapBirth)
        assertEquals(TimePrecision.EXACT_DAY, leapBirthday20.spec.precision)
        assertEquals(LocalDate(2004, 2, 29), leapBirthday20.spec.startsOn)

        val age18 = StoryDateResolver.resolveAge(18, leapBirth)
        assertEquals(LocalDate(2002, 2, 28), age18.spec.startsOn)
        assertEquals(LocalDate(2003, 2, 27), age18.spec.endsOn)
    }

    @Test
    fun `missing birth context stays unknown and asks for birth year`() {
        val age = StoryDateResolver.resolveAge(18, null)
        assertTrue(age.needsBirthYear)
        assertEquals(TimePrecision.UNKNOWN, age.spec.precision)
        assertNull(age.spec.startsOn)
        assertNull(age.spec.endsOn)
        assertEquals(18, age.spec.meta?.ageYears)

        val birthday = StoryDateResolver.resolveBirthday(21, BirthContext())
        assertTrue(birthday.needsBirthYear)
        assertEquals(TimePrecision.UNKNOWN, birthday.spec.precision)
    }

    @Test
    fun `before and after age resolve to honest open-ended windows`() {
        val ctx = BirthContext(birthYear = 1984)
        val before = StoryDateResolver.resolveRelativeAgeBound(10, "BEFORE", ctx)
        assertEquals(TimePrecision.OPEN_ENDED, before.spec.precision)
        assertEquals(LocalDate(1984, 1, 1), before.spec.startsOn)
        assertEquals(LocalDate(1994, 12, 31), before.spec.endsOn)

        val after = StoryDateResolver.resolveRelativeAgeBound(25, "AFTER", ctx)
        assertEquals(TimePrecision.OPEN_ENDED, after.spec.precision)
        assertEquals(LocalDate(2009, 1, 1), after.spec.startsOn)
        assertNull(after.spec.endsOn)
    }

    @Test
    fun `hemisphere seasons respect northern and southern cross-year windows`() {
        val northSummer = StoryDateResolver.resolveSeason(2010, Season.SUMMER, Hemisphere.NORTHERN)
        assertEquals(TimePrecision.SEASON, northSummer.precision)
        assertEquals(LocalDate(2010, 6, 1), northSummer.startsOn)
        assertEquals(LocalDate(2010, 8, 31), northSummer.endsOn)

        val southSummer = StoryDateResolver.resolveSeason(2010, Season.SUMMER, Hemisphere.SOUTHERN)
        assertEquals(LocalDate(2010, 12, 1), southSummer.startsOn)
        assertEquals(LocalDate(2011, 2, 28), southSummer.endsOn)
        assertTrue(southSummer.spansMultipleYears)

        val southSummerLeap = StoryDateResolver.resolveSeason(2011, Season.SUMMER, Hemisphere.SOUTHERN)
        assertEquals(LocalDate(2011, 12, 1), southSummerLeap.startsOn)
        assertEquals(LocalDate(2012, 2, 29), southSummerLeap.endsOn)

        val nextSummer = StoryDateResolver.resolveNextSeason(1994, Season.SUMMER, Hemisphere.NORTHERN)
        assertEquals(LocalDate(1995, 6, 1), nextSummer.startsOn)
    }

    @Test
    fun `childhood uses approximate window without school stereotypes`() {
        val unresolved = StoryDateResolver.resolveChildhood(null)
        assertTrue(unresolved.needsBirthYear)
        assertEquals(TimePrecision.UNKNOWN, unresolved.spec.precision)

        val resolved = StoryDateResolver.resolveChildhood(BirthContext(birthYear = 1984))
        assertEquals(TimePrecision.APPROXIMATE, resolved.spec.precision)
        assertEquals(TimeSemantics.WINDOW, resolved.spec.semantics)
        assertEquals(LocalDate(1984, 1, 1), resolved.spec.startsOn)
        assertEquals(LocalDate(1996, 12, 31), resolved.spec.endsOn)
    }
}
