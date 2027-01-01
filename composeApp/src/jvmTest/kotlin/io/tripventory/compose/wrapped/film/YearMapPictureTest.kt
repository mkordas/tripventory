package io.tripventory.compose.wrapped.film

import androidx.compose.ui.geometry.Offset
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.motion.host.MotionHostRefusal
import io.tripventory.compose.motion.host.MotionHostResult
import io.tripventory.compose.motion.host.MotionLocalEncoder
import io.tripventory.compose.motion.host.YearMapFilmHost
import io.tripventory.compose.motion.host.YearMapFrameSource
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.TravelAnalyticsItemDto
import io.tripventory.shared.api.TravelAnalyticsItemsDto
import io.tripventory.shared.api.TravelAnalyticsPeriodRequest
import io.tripventory.shared.domain.wrapped.YearMapFilmData
import io.tripventory.shared.domain.wrapped.YearMapFilmFile
import io.tripventory.shared.domain.wrapped.YearMapPrivacy
import kotlinx.coroutines.runBlocking
import java.io.OutputStream
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class YearMapPictureTest {
    private val open = YearMapPrivacy()
    private val demo = YearMapFixture.demo.film(open)

    private fun source(film: YearMapFilmData, width: Int = 180, workers: Int = 2) = YearMapFrameSource(YearMapFilmFile(locale = "pl", film = film), width, width * 16 / 9, workers = workers)
    private fun YearMapFrameSource.picture(n: Int) = ByteArray(width * height * 4).also { frame(n, it) }
    private fun difference(a: ByteArray, b: ByteArray) = a.indices.sumOf { abs((a[it].toInt() and 255) - (b[it].toInt() and 255)).toLong() }.toDouble() / a.size

    @Test fun anyFrameIsTheSameInAnyOrder() {
        source(demo).use { first ->
            val forward = listOf(40, 41, 42, 500).map { first.picture(it) }
            source(demo, workers = 1).use { second -> listOf(500, 42, 41, 40).map { second.picture(it) }.reversed().forEachIndexed { i, p -> assertContentEquals(forward[i], p) } }
        }
    }

    @Test fun theLoopJoinsWithoutAJumpOrARepeatedFrame() {
        for (film in listOf(demo, YearMapFixture.busy.film(open), YearMapFixture.one.film(open), YearMapFixture.demo.film(YearMapPrivacy(figuresOnly = true)))) source(film).use { source ->
            val last = source.frameCount - 1
            val seam = difference(source.picture(last), source.picture(0))
            val next = difference(source.picture(0), source.picture(1))
            assertTrue(seam > 0.0, "the last frame is not the first one again")
            assertTrue(seam < 1.2, "seam $seam after a usual step of $next")
            val t = source.script.timeline.totalMicros
            val (a, b, c) = listOf(source.script.camera(t - 16_667), source.script.camera(0), source.script.camera(16_667))
            assertEquals(c.lon - b.lon, b.lon - a.lon, 0.004)
            assertEquals(1.0, a.scale / b.scale, 0.002)
        }
    }

    @Test fun theFirstAndTheOpenedMaskAreComplete() {
        for (year in listOf(1999, 2011, 2026, 2027, 2040)) {
            val cut = YearMapDigits.cut(year, 42f, 396f, 996f, 34f)
            val bounds = cut.path.getBounds()
            assertTrue(bounds.left >= 30f && bounds.right <= 1050f && bounds.top >= 380f && bounds.bottom <= 1500f, "$year $bounds")
            assertTrue(cut.radius > 40f && bounds.contains(cut.pivot), "$year")
        }
        source(demo).use { s ->
            assertEquals(1f, s.script.opened(0, 26f))
            assertEquals(26f, s.script.opened(1_500_000, 26f), 0.01f)
            assertEquals(26f, s.script.opened(s.script.timeline.closeMicros, 26f), 0.01f)
            // No paper is left in the corners once the year is open.
            val p = s.picture(60 * 11 + 40)
            for (corner in listOf(0, 179, 180 * 319, 180 * 320 - 1)) assertTrue((p[corner * 4 + 2].toInt() and 255) > 30, "corner $corner")
        }
    }

    @Test fun thePosterStandsStill() {
        source(demo).use { s ->
            val t = s.script.timeline
            assertContentEquals(s.picture((t.posterMicros * 60 / 1_000_000).toInt()), s.picture((t.closeMicros * 60 / 1_000_000).toInt() - 1))
        }
    }

    @Test fun figuresOnlyShowsNothingAboutPlaces() {
        // Two people with the same figures and different countries get the same film.
        val quiet = YearMapPrivacy(figuresOnly = true)
        val a = YearMapFixture.demo.film(quiet)
        val b = YearMapFixture.islands.film(quiet).copy(inYear = a.inYear, newCount = a.newCount, total = a.total)
        assertEquals(a, b)
        source(a).use { s ->
            assertTrue(s.script.geometry.lands.isEmpty() && s.script.timeline.moments.isEmpty())
            assertEquals(11.0, s.script.geometry.middle)
            val spoken = s.words.transcript(a).joinToString()
            for (name in listOf("Japonia", "Peru", "Włochy", "marzec", "Marzec")) assertFalse(name in spoken, spoken)
        }
    }

    @Test fun hiddenHistoryLeavesNoTrace() {
        source(YearMapFixture.demo.film(YearMapPrivacy(showEarlier = false, showTotal = false))).use { s ->
            assertEquals(setOf("JPN", "ITA", "PER"), s.script.geometry.lands.keys)
            assertFalse("łącznie" in s.words.transcript(s.script.film).joinToString())
        }
    }

    @Test fun theMapIsWholeAroundThePacific() = runBlocking {
        val rings = WorldMapData.ensureLoaded()
        val islands = YearMapScript(YearMapFixture.islands.film(open), rings)
        for (land in islands.geometry.lands.values) {
            val at = islands.world.matrix().map(land.center)
            assertTrue(at.x in 15f..1065f && at.y in 480f..1040f, "${land.key} at $at")
        }
        // Fiji lies on both sides of 180 degrees and stays one group of islands.
        assertTrue(islands.geometry.lands.getValue("FJI").main.width < 0.12f)
        // Visits at the usual edge of the map move the edge, not the islands.
        assertEquals(11.0, YearMapGeometry.middleFor(listOf(138.0, -75.0)))
        assertTrue(YearMapGeometry.middleFor(listOf(-172.0, 178.0)) != 11.0)
        val geometry = islands.geometry
        for ((lon, lat) in listOf(0.0 to 0.0, 120.0 to 40.0, -60.0 to -35.0)) {
            val (x, y) = geometry.unproject(YearMapProjection.point(lon, lat))
            assertEquals(lon, x, 1e-3); assertEquals(lat, y, 1e-3)
        }
        // Close up, a step to the north goes straight up even far from the middle of the map.
        val m = YearMapCamera(130.0, 55.0, 2000.0).matrix()
        val up = m.map(YearMapProjection.point(130.0, 55.2)) - m.map(YearMapProjection.point(130.0, 55.0))
        assertTrue(abs(up.x) < 0.02f * abs(up.y), "$up")
        assertEquals(Offset(540f, 860f).x, m.map(YearMapProjection.point(130.0, 55.0)).x, 0.5f)
    }

    @Test fun everyLanguageHasItsOwnWordsAndForms() {
        fun words(code: String) = YearMapWords(UiStrings(UiLanguages.fromTag(code)))
        val pl = words("pl")
        assertEquals(listOf("kraj", "kraje", "krajów", "krajów", "kraje", "krajów").map { "$it w tym roku" }, listOf(1, 2, 5, 12, 22, 101).map(pl::countries))
        assertEquals(listOf("nowy", "nowe", "nowych", "nowych", "nowe"), listOf(1, 2, 5, 12, 22).map(pl::fresh))
        assertEquals("country this year" to "countries this year", words("en").countries(1) to words("en").countries(101))
        assertEquals(listOf(3, 2, 23), pl.figures(demo).map { it.first })
        assertEquals(1, pl.figures(YearMapFixture.one.film(YearMapPrivacy(showTotal = false))).size)
        for (code in YearMapFilmFile.LOCALES) {
            val text = words(code).transcript(demo).joinToString()
            assertFalse("yearMap." in text || "{" in text, text)
        }
        assertEquals("Tu wracam", pl.opening(YearMapFixture.returns.film(open)))
        assertEquals("2026 do dziś", pl.opening(demo.copy(ongoing = true)))
    }

    private fun api(unlisted: Boolean = false, calls: MutableList<String> = mutableListOf()): TravelDataApi {
        val keys = listOf("JPN", "ITA", "PER", "FRA", "CUB")
        fun item(key: String, status: String, first: String?, last: String? = first) = TravelAnalyticsItemDto("COUNTRY", status, entityId = "id-$key", stays = 1, staysAtLeast = false, firstDay = first, lastDay = last)
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TravelDataApi::class.java)) { _, method, args ->
            calls += method.name
            when (method.name) {
                "countriesProgress" -> CountryProgressDto(0, emptyList(), (if (unlisted) keys - "JPN" else keys).map { CountryItemDto("id-$it", it, mapKey = it) })
                "travelAnalyticsItems" -> {
                    assertEquals("COUNTRY" to "ALL", args[1] to args[2])
                    val period = args[0] as TravelAnalyticsPeriodRequest
                    when {
                        period.year != null -> if (args[3] == null) TravelAnalyticsItemsDto(listOf(item("JPN", "NEW", "2026-03-04"), item("ITA", "REVISITED", "2026-05-01")), "next")
                            else TravelAnalyticsItemsDto(listOf(item("PER", "NEW", "2026-09-01")))
                        period.to != null -> { assertEquals("2025-12-31", period.to); TravelAnalyticsItemsDto(listOf(item("ITA", "NEW", "2019-01-01"), item("FRA", "NEW", "2018-01-01"))) }
                        else -> TravelAnalyticsItemsDto(listOf(item("JPN", "NEW", "2026-03-04"), item("CUB", "NEW", null)))
                    }
                }
                else -> throw UnsupportedOperationException(method.name)
            }
        } as TravelDataApi
    }

    @Test fun theCountriesComeFromTheAnalyticsInAFewReads() = runBlocking {
        val calls = mutableListOf<String>()
        val history = loadYearMap(api(calls = calls), 2026, 2027)
        assertEquals(listOf("JPN", "ITA", "PER"), history.countries.filter { it.status.inYear }.map { it.key })
        assertEquals(listOf(2, 5, 1), listOf(history.newCount, history.total, history.undated))
        assertEquals(5, calls.size)
        assertFalse(history.ongoing)
        assertTrue(loadYearMap(api(), 2026, 2026).ongoing)
        assertFailsWith<IllegalStateException> { loadYearMap(api(unlisted = true), 2026, 2027) }
        Unit
    }

    @Test fun theExporterDrawsEveryFrameOnceAndNeedsAGoAhead() {
        val out = Files.createTempDirectory("year-map").toFile()
        try {
            val seen = mutableListOf<Int>()
            val encoder = object : MotionLocalEncoder {
                override val synthetic = true
                override fun encode(width: Int, height: Int, fps: Int, frameCount: Int, frames: (Int, ByteArray) -> Unit, out: OutputStream) {
                    val pixels = ByteArray(width * height * 4)
                    for (n in 0 until frameCount) { frames(n, pixels); seen += n }
                    out.write(1)
                }
            }
            val host = YearMapFilmHost(encoder) { it.profile.copy(width = 54, height = 96) }
            val text = YearMapFilmFile.encode(YearMapFilmFile(locale = "pl", film = demo))
            assertEquals(MotionHostRefusal.NOT_AUTHORIZED, assertIs<MotionHostResult.Refused>(host.export(text, out, false)).reason)
            assertEquals(MotionHostRefusal.INVALID_SCRIPT, assertIs<MotionHostResult.Refused>(host.export("{}", out, true)).reason)
            assertEquals(MotionHostRefusal.CANCELLED, assertIs<MotionHostResult.Refused>(host.export(text, out, true, cancelled = { seen.size > 20 })).reason)
            assertEquals(0, out.list()!!.size)
            seen.clear()
            val saved = assertIs<MotionHostResult.Saved>(host.export(text, out, true))
            assertEquals((0 until 900).toList(), seen)
            assertEquals("tripventory-year-on-the-map-2026-4k60.mp4", saved.file.name)
        } finally { out.deleteRecursively() }
    }
}
