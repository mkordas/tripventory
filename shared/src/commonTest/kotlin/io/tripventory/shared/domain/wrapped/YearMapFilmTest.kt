package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.analytics.*
import kotlinx.datetime.LocalDate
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
        // A stay across New Year's Eve that may belong to either year counts nowhere, and the total is only the least.
        val possible = YearMapPlanner.plan(2026, rows + row("CUB", "2025-12-30", "POSSIBLE"), before)
        assertEquals(3, possible.film(open).inYear)
        assertEquals(23 to true, possible.total to possible.totalAtLeast)
    }

    @Test fun aMissingDateNeverProvesAnEarlierVisit() {
        val undated = listOf(row("CUB", null), row("JPN", null), row("CUB", null))
        val history = YearMapPlanner.plan(2026, rows, before, undated)
        assertFalse(history.countries.any { it.key == "CUB" }, "nobody knows whether it was before the year")
        assertEquals(1, history.undated, "Japan has a dated visit, Cuba is one country")
        // 23 are certain, and the film says that there may be more.
        val film = history.film(open)
        assertEquals(23 to true, film.total to film.totalAtLeast)
        assertNull(film.milestone)
        val hidden = history.film(YearMapPrivacy(showTotal = false))
        assertEquals(null to false, hidden.total to hidden.totalAtLeast)
    }

    @Test fun onlyUndatedRecordsBeforeTheFirstVisitAreNoHistory() {
        val history = YearMapPlanner.plan(2026, listOf(row("JPN", "2026-03-04"), row("PER", "2026-09-02")), emptyList(), listOf(row("CUB", null)))
        assertEquals(listOf(YearMapStatus.VISITED, YearMapStatus.VISITED), history.countries.map { it.status })
        assertNull(history.newCount); assertNull(history.total); assertNull(history.milestone)
    }

    @Test fun twoRowsOfOneCountryAreOneCountryAndUnknownRowsAreNone() {
        val history = YearMapPlanner.plan(2026, listOf(row("ITA", "2026-02-01"), row("ITA", "2026-05-10", "REVISITED"), row("QAT", "2026-05-11", "TRANSIT")), before + before)
        assertEquals(listOf("ITA" to YearMapStatus.RETURN), history.countries.filter { it.status.inYear }.map { it.key to it.status })
        assertEquals(21, history.total)
    }

    /** The same facts through the analytics that the annual card shows. Later years, transit at an airport and repeated stays included. */
    @Test fun theFilmAgreesWithTheAnnualCard() {
        fun fact(key: String, day: String?, id: String = "$key-$day", kind: AnalyticsKind = AnalyticsKind.COUNTRY) =
            AnalyticsEvidence(key, kind, day?.let { WrappedSpan(LocalDate.parse(it), LocalDate.parse(it)) }, day != null, AnalyticsSource(kind, id))
        val facts = AnalyticsFacts(earlier.map { fact(it, "2019-05-01") } + listOf(
            fact("JPN", "2026-03-04"), fact("JPN", "2026-03-04", "again"), fact("JPN", "2026-11-20"), fact("ITA", "2026-05-10"), fact("PER", "2026-09-02"),
            fact("DOH", "2026-09-01", kind = AnalyticsKind.AIRPORT), fact("ISL", "2027-01-01"), fact("KOR", "2028-02-01"),
        ))
        fun items(period: AnalyticsPeriod) = TravelAnalytics.items(facts, period, AnalyticsItemKind.COUNTRY, AnalyticsStatus.ALL).map { it as AnalyticsEntityItem }
            .map { YearMapEvidence(it.entityId, it.status.name, null, it.firstDay?.toString(), it.lastDay?.toString(), it.stays, it.staysAtLeast, it.unknownReason == AnalyticsUnknownReason.UNDATED_SOURCE) }
        for (year in listOf(2026, 2027)) {
            val history = YearMapPlanner.plan(year, items(AnalyticsPeriod.Year(year)), items(AnalyticsPeriod.Range(LocalDate(1900, 1, 1), LocalDate(year - 1, 12, 31))))
            val card = TravelAnalytics.summarize(facts, AnalyticsPeriod.Year(year), true, LocalDate(2029, 1, 1)).kinds.single { it.kind == AnalyticsKind.COUNTRY }
            val film = history.film(open)
            assertEquals(listOf(card.inPeriod, card.new, card.revisited), listOf(film.inYear, film.newCount, film.visited.count { it.status == YearMapStatus.RETURN }), "$year")
            // Iceland on New Year's Day belongs to 2027, Korea to neither film.
            assertEquals(if (year == 2026) 23 else 24, film.total)
            assertFalse(film.countries.any { it.key == "KOR" })
        }
        assertEquals(11, YearMapPlanner.plan(2026, items(AnalyticsPeriod.Year(2026)), before).countries.first().againIn)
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
        // The first of a month may stand for the whole month, so it puts nobody in the 25th place.
        val coarse = four.dropLast(1) + row("ARG", "2026-04-01", last = "2026-04-30", coarse = true)
        assertNull(YearMapPlanner.plan(2026, coarse, before).milestone)
        assertTrue(YearMapPlanner.plan(2026, coarse, before).approximateOrder)
    }

    @Test fun whatIsHiddenIsNotInTheFilm() {
        val quiet = year.film(YearMapPrivacy(showEarlier = false, showTotal = false))
        assertTrue(quiet.earlier.isEmpty() && quiet.total == null && quiet.milestone == null)
        for (figuresOnly in listOf(true, false)) for (showEarlier in listOf(true, false)) for (showTotal in listOf(true, false)) {
            val film = year.film(YearMapPrivacy(figuresOnly, showEarlier, showTotal))
            val saved = YearMapFilmFile.encode(YearMapFilmFile(locale = "pl", film = film))
            assertEquals(!figuresOnly, "JPN" in saved)
            assertEquals(!figuresOnly && showEarlier, "THA" in saved)
            assertEquals(showTotal, "\"total\":23" in saved)
            assertEquals(3, film.inYear)
        }
        // A milestone would say the hidden total aloud.
        val round = YearMapPlanner.plan(2026, listOf("PER", "CHL", "BOL", "ARG").mapIndexed { i, key -> row(key, "2026-0${i + 1}-10") }, before)
        assertNotNull(round.film(open).milestone)
        assertNull(round.film(YearMapPrivacy(showTotal = false)).milestone)
        assertNull(round.film(YearMapPrivacy(figuresOnly = true)).milestone)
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
            for (m in t.moments) if (m.held) assertTrue(m.endMicros - m.settledMicros >= 1_200_000, "a name stays long enough to read")
        }
        assertEquals(15_000_000, YearMapTimeline(year.film(open)).totalMicros)
        assertEquals(900, YearMapTimeline(year.film(open)).frames(60))
        assertEquals(10_000_000, YearMapTimeline(YearMapPlanner.plan(2026, rows.take(1), before).film(open)).totalMicros)
    }

    private fun film(n: Int) = YearMapFilmData(2026, (0 until n).map { YearMapCountry("${'A' + it / 26}${'A' + it % 26}X", YearMapStatus.NEW, month = it * 12 / n + 1) }, n, n, n)

    /** A figure that jumps from 1 to 8 looks like seven lost countries. */
    @Test fun everyCountryOfTheYearHasItsNameAndItsOwnStepOfTheFigure() {
        for (n in listOf(1, 2, 3, 4, 5, 6, 8, 9, 23, 51, 133, 250)) for (size in listOf(1, 4, 300)) {
            val film = film(n)
            val t = YearMapTimeline(film, group = { all -> all.chunked(size).map { YearMapPart(it) } })
            assertEquals(film.visited, t.moments.map { it.country }, "$n")
            assertEquals(film.visited, t.sights.flatMap { it.countries }, "$n")
            assertTrue(t.totalMicros in 10_000_000L..60_000_000L && t.totalMicros % 500_000L == 0L && t.frames(60) <= 3_600, "$n ${t.totalMicros}")
            var last = 0
            for (frame in 0 until t.frames(60)) {
                val now = t.countAt(t.microsAt(frame))
                assertTrue(now - last in 0..1, "$n countries: from $last to $now")
                last = now
            }
            if (t.brisk) t.moments.forEachIndexed { i, m -> assertEquals(i + 1, t.countAt(m.settledMicros), "the name and the figure change together") }
            assertTrue(t.moments.last().endMicros <= t.overviewMicros + 300_000)
            // Up to a busy year nobody has to guess a name that only flashed.
            if (n <= 51) assertTrue(t.moments.all { it.endMicros - it.settledMicros >= 340_000 }, "$n")
        }
    }

    /** Spain in January and December, known to a month; Brazil new in February and again in November; Poland is home. */
    private val twice = YearMapPlanner.plan(2026, listOf(
        row("ESP", "2026-01-01", "REVISITED", last = "2026-12-31", coarse = true).copy(visits = listOf("2026-01-01", "2026-12-01")),
        row("BRA", "2026-02-03", last = "2026-11-20", stays = 2).copy(visits = listOf("2026-02-03", "2026-11-08")),
        row("POL", "2026-01-20", "REVISITED", last = "2026-12-28", stays = 3).copy(visits = listOf("2026-01-20", "2026-03-01", "2026-12-28")),
        row("PER", "2026-11-02"), row("CHL", "2026-11-12"),
    ), before, home = "POL")

    @Test fun aRepeatedVisitComesBackByNameAndLeavesTheFigureAlone() {
        val once = twice.film(open)
        val all = twice.film(YearMapPrivacy(showRepeats = true))
        assertEquals(listOf("ESP 1", "POL 1", "BRA 2", "PER 11", "CHL 11"), once.steps.map { "${it.country.key} ${it.country.month}" })
        assertEquals(listOf("ESP 1", "POL 1", "BRA 2", "PER 11", "BRA 11 again", "CHL 11", "ESP 12 again"), all.steps.map { "${it.country.key} ${it.country.month}${if (it.again) " again" else ""}" })
        // Every figure is the same in both films; a first visit stays new on the map and its repetition is a return.
        assertEquals(listOf(once.inYear, once.newCount, once.total, once.peakMonth), listOf(all.inYear, all.newCount, all.total, all.peakMonth))
        assertEquals(once.countries, all.countries)
        assertEquals(listOf(YearMapStatus.NEW, YearMapStatus.RETURN), all.steps.filter { it.country.key == "BRA" }.map { it.country.status })
        for (film in listOf(once, all)) {
            val t = YearMapTimeline(film)
            assertEquals(film.steps.map { it.country }, t.moments.map { it.country })
            var count = 0
            for (m in t.moments) {
                if (!m.again) count++
                assertEquals(count, t.countAt(m.settledMicros), m.country.key)
            }
            assertEquals(5, t.countAt(t.finaleMicros))
            assertEquals(film.repeats.isEmpty(), t.pulses.isNotEmpty())
        }
        // Two countries with one repetition still fit the slow film.
        val small = YearMapPlanner.plan(2026, listOf(row("ESP", "2026-01-05", "REVISITED", last = "2026-12-20", stays = 2).copy(visits = listOf("2026-01-05", "2026-12-20"))), before)
        assertEquals(listOf(false, true), YearMapTimeline(small.film(YearMapPrivacy(showRepeats = true))).moments.map { it.again })
    }

    @Test fun repeatedVisitsFollowThePrivacyAndTheStrictFile() {
        assertTrue(twice.film(YearMapPrivacy(figuresOnly = true, showRepeats = true)).repeats.isEmpty())
        val file = YearMapFilmFile(locale = "pl", film = twice.film(YearMapPrivacy(showRepeats = true)))
        val text = YearMapFilmFile.encode(file)
        assertEquals(file, YearMapFilmFile.decode(text))
        assertFalse("2026-" in text, "no day leaves the app")
        assertNull(YearMapFilmFile.decode(text.replace("\"after\":5", "\"after\":9")))
        assertNull(YearMapFilmFile.decode(text.replace("{\"key\":\"ESP\",\"month\":12", "{\"key\":\"THA\",\"month\":12")))
        // A file from before repeated visits existed still opens.
        assertNotNull(YearMapFilmFile.decode(YearMapFilmFile.encode(file.copy(film = twice.film(open))).replace(",\"repeats\":[]", "")))
    }

    @Test fun denseRepeatHistoryDoesNotOfferAnUnencodableFilm() {
        // Three countries every odd day, one on every even day. Each stretch is a genuine
        // separate visit when another country is on record between the stays.
        val days = (1..365).map { LocalDate.fromEpochDays(LocalDate(2026, 1, 1).toEpochDays() + it - 1).toString() }
        val odd = days.filterIndexed { i, _ -> i % 2 == 0 }
        val even = days.filterIndexed { i, _ -> i % 2 == 1 }
        val dense = YearMapPlanner.plan(2026, listOf("ESP", "BRA", "PER", "CHL").mapIndexed { i, key ->
            val visits = if (i < 3) odd else even
            row(key, visits.first(), last = visits.last(), stays = visits.size).copy(visits = visits)
        }, before)
        assertEquals(727, dense.repeats.size)
        assertNull(dense.repeatCandidate(open))
        val once = dense.film(open)
        assertEquals(4, once.inYear)
        assertEquals(4, once.steps.size)
        assertEquals(once, YearMapFilmFile.decode(YearMapFilmFile.encode(YearMapFilmFile(locale = "pl", film = once)))?.film)
        assertTrue(dense.film(YearMapPrivacy(figuresOnly = true, showRepeats = true)).repeats.isEmpty())
    }

    @Test fun repeatModeMustQualifyTheActualCameraTimelineAtBothFrameRates() {
        val small = assertNotNull(twice.repeatCandidate(open))
        assertTrue(YearMapTimeline(small).hasReadableRepeatNames())
        val dense = small.copy(repeats = List(80) { YearMapRepeat("ESP", 12, small.inYear) })
        // Long, separate camera flights consume the reading window even below the early count limit.
        val timeline = YearMapTimeline(dense) { countries -> countries.map { YearMapPart(listOf(it), 1_500_000L) } }
        assertFalse(timeline.hasReadableRepeatNames())
        assertEquals(dense.steps.size, timeline.moments.size)
    }

    /** A country that stays longer without a reason looks like a film that hangs. */
    @Test fun aLongRowHasAnEvenRhythmAndStopsOnlyAtAMilestone() {
        fun stays(t: YearMapTimeline) = t.moments.map { it.endMicros - it.settledMicros }
        val even = YearMapTimeline(film(30), group = { all -> all.chunked(5).map { YearMapPart(it) } })
        assertFalse(even.moments.any { it.held })
        assertTrue(stays(even).max() < 2 * stays(even).min(), "${stays(even)}")
        // The first country comes soon after the year has opened.
        assertTrue(even.moments.first().settledMicros - even.openMicros < 500_000)
        val round = YearMapTimeline(film(30).copy(total = 50, milestone = YearMapMilestone(25, "AEX")))
        assertEquals(listOf("AEX"), round.moments.filter { it.held }.map { it.country.key })
        assertEquals(round.moments.maxOf { it.endMicros - it.settledMicros }, round.moments.single { it.held }.let { it.endMicros - it.settledMicros })
        val again = YearMapTimeline(film(8).let { f -> f.copy(countries = f.countries.mapIndexed { i, c -> if (i == 0) c.copy(againIn = 12) else c }) })
        assertNotNull(again.pulses["AAX"])
    }
}
