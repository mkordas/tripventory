package io.tripventory.shared.domain.wrapped

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class YearMapFilmTest {
    private val earlier = "ITA DEU FRA ESP PRT AUT CZE SVK HUN HRV GRC GBR IRL NOR SWE DNK NLD BEL CHE USA THA".split(' ')
    private fun row(key: String, first: String?, status: String = "NEW", last: String? = first, stays: Int = 1, coarse: Boolean = false, undated: Boolean = false) =
        YearMapEvidence(key, status, null, first, last, stays, coarse, undated)
    private val before = earlier.map { row(it, "2019-05-01") }
    private val rows = listOf(row("PER", "2026-09-02"), row("JPN", "2026-03-04", last = "2026-11-20", stays = 2), row("ITA", "2026-05-10", "REVISITED"))
    private val year = YearMapPlanner.plan(2026, rows, before)
    private val open = YearMapPrivacy()

    @Test fun twoNewThreeInTheYearTwentyThreeInTotal() {
        val film = year.film(open)
        assertEquals(listOf(3, 2, 23), listOf(film.inYear, film.newCount, film.total))
        assertEquals(listOf("JPN", "ITA", "PER"), film.visited.map { it.key })
        assertEquals(listOf(YearMapStatus.NEW, YearMapStatus.RETURN, YearMapStatus.NEW), film.visited.map { it.status })
        assertEquals(listOf<Int?>(3, 5, 9), film.visited.map { it.month })
        // The second stay in Japan pulses and changes no figure.
        assertEquals(11, film.visited.first().againIn)
        assertEquals(20, film.earlier.size)
        assertTrue(film.chronological)
    }

    @Test fun uncertainHistoryIsNeverCalledNew() {
        assertNull(YearMapPlanner.plan(2026, rows, emptyList()).newCount, "the records begin in this year")
        assertNull(YearMapPlanner.plan(2026, rows, emptyList()).total)
        val unknown = YearMapPlanner.plan(2026, rows + row("MAR", "2026-10-01", "FIRST_UNKNOWN"), before)
        assertNull(unknown.newCount)
        assertNull(unknown.milestone)
        assertEquals(24, unknown.total)
        assertEquals(YearMapStatus.VISITED, unknown.countries.single { it.key == "MAR" }.status)
        val undatedVisit = YearMapPlanner.plan(2026, listOf(row("MAR", "2026-10-01", undated = true)), before)
        assertEquals(YearMapStatus.VISITED, undatedVisit.countries.first().status)
        // A stay across New Year's Eve that may belong to either year counts nowhere and leaves the total open.
        val possible = YearMapPlanner.plan(2026, rows + row("CUB", "2025-12-30", "POSSIBLE"), before)
        assertEquals(3, possible.film(open).inYear)
        assertNull(possible.total)
    }

    @Test fun undatedCountriesCountOnlyWhenNoLaterYearCouldClaimThem() {
        val undated = listOf(row("CUB", null), row("JPN", null))
        assertEquals(24, YearMapPlanner.plan(2026, rows, before, undated).total)
        val archive = YearMapPlanner.plan(2026, rows, before, undated, laterRecords = true)
        assertNull(archive.total)
        assertFalse(archive.countries.any { it.key == "CUB" })
        assertEquals(2, archive.undated)
    }

    @Test fun aWholeYearIsNotJanuary() {
        val history = YearMapPlanner.plan(2026, listOf(row("PER", "2026-01-01", last = "2026-12-31", coarse = true), row("CHL", "2026-04-01", last = "2026-04-30", coarse = true)), before)
        assertEquals(listOf("CHL" to 4, "PER" to null), history.countries.filter { it.status.inYear }.map { it.key to it.month })
        assertTrue(history.countries.all { it.againIn == null })
        assertFalse(history.film(open).chronological)
    }

    @Test fun aMilestoneNeedsACertainOrder() {
        val four = listOf("A1", "B", "C", "D").mapIndexed { i, _ -> row(listOf("PER", "CHL", "BOL", "ARG")[i], "2026-0${i + 1}-10") }
        assertEquals(YearMapMilestone(25, "ARG"), YearMapPlanner.plan(2026, four, before).milestone)
        val sameDay = four.dropLast(2) + row("BOL", "2026-04-10") + row("ARG", "2026-04-10")
        assertNull(YearMapPlanner.plan(2026, sameDay, before).milestone)
        assertNull(YearMapPlanner.plan(2026, four, before).peakMonth)
        assertEquals(4, YearMapPlanner.plan(2026, sameDay, before).peakMonth)
    }

    @Test fun whatIsHiddenIsNotInTheFilm() {
        val quiet = year.film(YearMapPrivacy(showEarlier = false, showTotal = false))
        assertTrue(quiet.earlier.isEmpty() && quiet.total == null && quiet.milestone == null)
        val figures = year.film(YearMapPrivacy(figuresOnly = true))
        assertTrue(figures.countries.isEmpty() && figures.peakMonth == null)
        val text = YearMapFilmFile.encode(YearMapFilmFile(locale = "pl", film = figures))
        for (key in earlier + listOf("JPN", "PER")) assertFalse(key in text, key)
        assertFalse("2026-" in YearMapFilmFile.encode(YearMapFilmFile(locale = "pl", film = year.film(open))), "no day leaves the app")
    }

    @Test fun aFileIsStrict() {
        val file = YearMapFilmFile(locale = "pl", film = year.film(open))
        val text = YearMapFilmFile.encode(file)
        assertEquals(file, YearMapFilmFile.decode(text))
        assertEquals(2160 to 3840, file.profile.let { it.width to it.height })
        assertNull(YearMapFilmFile.decode(text.replaceFirst("{", "{\"note\":\"x\",")))
        assertNull(YearMapFilmFile.decode(text.replace("\"inYear\":3", "\"inYear\":4")))
        assertNull(YearMapFilmFile.decode(text.replace("\"JPN\"", "\"../x\"")))
        assertNull(YearMapFilmFile.decode(text.replace("\"total\":23", "\"total\":2")))
        assertNull(TravelFilmFile.decode(text))
    }

    @Test fun theFigureCountsWithTheColourAndStandsBeforeThePoster() {
        val many = YearMapPlanner.plan(2026, (1..40).map { row("${'A' + (it - 1) / 26}${'A' + (it - 1) % 26}X", "2026-%02d-%02d".let { _ -> "2026-${((it - 1) / 4 + 1).toString().padStart(2, '0')}-${(it % 4 + 1).toString().padStart(2, '0')}" }) }, before)
        for (film in listOf(year.film(open), many.film(open), year.film(YearMapPrivacy(figuresOnly = true)))) {
            val t = YearMapTimeline(film)
            var shown = 0
            for (n in 0 until t.frames(60)) {
                val now = t.countAt(t.microsAt(n))
                assertTrue(now >= shown, "the figure never goes back")
                if (!film.figuresOnly) assertEquals(now, film.visited.count { t.fill(it.key, t.microsAt(n)) >= 1f })
                shown = now
            }
            assertEquals(film.inYear, t.countAt(t.finaleMicros))
            assertTrue(t.closeMicros - t.posterMicros >= 3_000_000)
            assertEquals(if (film.figuresOnly) emptySet() else film.visited.map { it.key }.toSet(), t.reveals.keys)
            for (m in t.moments) assertTrue(m.endMicros - m.settledMicros >= 1_200_000, "a name stays long enough to read")
        }
        assertEquals(15_000_000, YearMapTimeline(year.film(open)).totalMicros)
        assertEquals(900, YearMapTimeline(year.film(open)).frames(60))
        assertEquals(4, YearMapTimeline(many.film(open)).moments.size)
        assertEquals(10_000_000, YearMapTimeline(YearMapPlanner.plan(2026, rows.take(1), before).film(open)).totalMicros)
    }

    @Test fun theChoiceOfStopsIsStable() {
        val places = mapOf("JPN" to (36.0 to 138.0), "ITA" to (42.0 to 12.0), "PER" to (-9.0 to -75.0), "CHL" to (-30.0 to -71.0), "KOR" to (36.0 to 128.0))
        val film = YearMapPlanner.plan(2026, rows + row("CHL", "2026-09-12") + row("KOR", "2026-03-20"), before).film(open)
        val a = YearMapTimeline(film, places::get)
        assertEquals(a.moments, YearMapTimeline(film.copy(), places::get).moments)
        assertEquals("JPN", a.moments.first().country.key)
        assertFalse(a.moments.any { it.country.key == "KOR" }, "a neighbour of the first stop is not a second one")
        assertEquals(a.moments.map { film.visited.indexOf(it.country) }.sorted(), a.moments.map { film.visited.indexOf(it.country) })
        assertNotNull(a.pulses["JPN"])
        assertNotEquals(0, a.pulses.size)
    }
}
