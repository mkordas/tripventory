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
        for (film in listOf(demo, YearMapFixture.busy.film(open), YearMapFixture.europe.film(open), YearMapFixture.one.film(open), YearMapFixture.demo.film(YearMapPrivacy(figuresOnly = true)))) source(film).use { source ->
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
            // No paper is left at the edges once the year is open: the map reaches both sides. Its corners are as dark as the paper.
            val p = s.picture(60 * 11 + 40)
            for (edge in listOf(180 * 130, 180 * 131 - 1)) assertTrue((p[edge * 4 + 2].toInt() and 255) > 32, "edge $edge ${p[edge * 4 + 2].toInt() and 255}")
        }
    }

    /** Each country lies between the words and the figure when its name is up, also in the densest year. */
    @Test fun theCameraShowsEveryCountryWithItsName() {
        for (film in listOf(YearMapFixture.busy, YearMapFixture.islands, YearMapFixture.crowd).map { it.film(open) }) source(film, 54).use { s ->
            val script = s.script
            assertEquals(film.visited, script.timeline.moments.map { it.country })
            for (m in script.timeline.moments) {
                val at = script.camera((m.settledMicros + m.endMicros) / 2).matrix().map(script.geometry.lands.getValue(m.country.key).center)
                assertTrue(at.x in 20f..1060f && at.y in 480f..1130f, "${m.country.key} at $at")
            }
        }
    }

    /** From frame to frame the picture neither jumps nor changes its speed suddenly, on the longest flights as well. */
    @Test fun theCameraFliesSmoothly() {
        val rings = runBlocking { WorldMapData.ensureLoaded() }
        for ((name, history) in mapOf("busy" to YearMapFixture.busy, "islands" to YearMapFixture.islands)) {
            val script = YearMapScript(history.film(open), rings)
            val t = script.timeline
            // Where a point 300 pixels from the middle moves within one frame, by the way of the picture and by its scale.
            val steps = (70 until (t.closeMicros * 60 / 1_000_000).toInt()).map { n ->
                val a = script.camera(t.microsAt(n)); val b = script.camera(t.microsAt(n + 1))
                val shift = a.matrix().map(YearMapProjection.point(b.lon, b.lat)) - Offset(540f, a.focusY.toFloat())
                Triple(shift.x.toDouble(), shift.y.toDouble(), 300 * kotlin.math.ln(b.scale / a.scale))
            }
            val speed = steps.map { kotlin.math.sqrt(it.first * it.first + it.second * it.second + it.third * it.third) }
            val change = steps.zipWithNext { a, b -> kotlin.math.sqrt(listOf(a.first - b.first, a.second - b.second, a.third - b.third).sumOf { it * it }) }
            println("CAMERA $name fastest ${speed.max()} sudden ${change.max()} at frame ${70 + change.indexOf(change.max())} of ${t.frames(60)}")
            assertTrue(speed.max() < 85, "$name ${speed.max()}")
            assertTrue(change.max() < 12, "$name ${change.max()}")
        }
    }

    /** A country alone in the ocean is more than a point, and one picture never holds it together with half a continent. */
    @Test fun aSmallCountryAloneComesClose() {
        val film = io.tripventory.shared.domain.wrapped.YearMapPlanner.plan(2026, listOf("ARE", "KEN", "HKG", "CHN", "MAC", "SYC", "ROU", "NLD").mapIndexed { i, key -> YearMapFixture.row(key, "2026-05-${i + 10}") }, emptyList()).film(open)
        source(film, 54).use { s ->
            for (key in listOf("SYC", "HKG", "MAC")) {
                val sight = s.script.timeline.sights.single { it.countries.any { c -> c.key == key } }
                val land = s.script.geometry.lands.getValue(key)
                val camera = s.script.camera(sight.startMicros + sight.travelMicros)
                assertEquals(1, sight.countries.size, key)
                assertTrue(camera.scale > 30 * s.script.world.scale, "$key ${camera.scale}")
                if (key == "SYC") assertTrue(land.remote && land.piece * camera.scale > 60, "${land.piece * camera.scale} pixels")
            }
        }
    }

    /** The second time in Japan: its name and month come back with the sign of a return, the figure and the colour of the map stay. */
    @Test fun aRepeatedVisitIsDrawnAndSaid() {
        val history = io.tripventory.shared.domain.wrapped.YearMapPlanner.plan(2026, listOf(
            YearMapFixture.row("JPN", "2026-03-04", last = "2026-11-20", stays = 2).copy(visits = listOf("2026-03-04", "2026-11-20")), YearMapFixture.row("PER", "2026-09-02")), listOf(YearMapFixture.row("ITA", "2019-05-01")))
        source(history.film(YearMapPrivacy(showRepeats = true))).use { s ->
            val t = s.script.timeline
            assertEquals(listOf("JPN", "PER", "JPN"), t.moments.map { it.country.key })
            val said = s.words.transcript(s.script.film)
            assertEquals(listOf("Japonia, Marzec, nowe", "Peru, Wrzesień, nowe", "Japonia, Listopad, powrót"), said.subList(1, 4))
            assertEquals(2, t.countAt(t.moments[2].endMicros - 1))
            val middle = s.script.camera(t.moments[2].endMicros - 100_000).matrix().map(s.script.geometry.lands.getValue("JPN").center)
            assertTrue(middle.x in 400f..680f, "$middle")
        }
        source(history.film(open)).use { s -> assertEquals(listOf("JPN", "PER"), s.script.timeline.moments.map { it.country.key }) }
    }

    /** A quick tour of small neighbours comes close; one picture of half the world would show ten points on one spot. */
    @Test fun neighbouringIslandsShareOneClosePicture() {
        val islands = "SXM MAF AIA BLM VGB VIR PRI".split(' ')
        val film = io.tripventory.shared.domain.wrapped.YearMapPlanner.plan(2026, (listOf("ESP", "BRA") + islands + "USA").mapIndexed { i, key -> YearMapFixture.row(key, "2026-07-${(i + 10)}") }, emptyList()).film(open)
        source(film, 54).use { s ->
            val sight = s.script.timeline.sights.single { it.countries.any { c -> c.key == "SXM" } }
            assertEquals(islands, sight.countries.map { it.key })
            assertTrue(s.script.camera(sight.startMicros + sight.travelMicros).scale > 12 * s.script.world.scale)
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
            assertTrue(at.x in 24f..1056f && at.y in 480f..1040f, "${land.key} at $at")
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
        assertEquals(listOf(3, 2, 23), pl.figures(demo).map { it.value })
        assertEquals(1, pl.figures(YearMapFixture.one.film(YearMapPrivacy(showTotal = false))).size)
        assertEquals(listOf("3 kraje w tym roku", "co najmniej 22 łącznie"), pl.figures(YearMapFixture.uncertain.film(open)).map { it.spoken })
        assertEquals("22+", pl.figures(YearMapFixture.uncertain.film(open)).last().shown)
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

    /** Everyone comes home after a journey; only the home country of the settings is left out, and only when something repeats. */
    @Test fun comingHomeIsNoFurtherVisit() = runBlocking {
        fun visits(vararg days: String) = days.map { io.tripventory.shared.api.TravelAnalyticsRangeDto(it, it) }
        val api = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(TravelDataApi::class.java)) { _, method, args ->
            when (method.name) {
                "countriesProgress" -> CountryProgressDto(0, emptyList(), listOf("POL" to "PL", "ESP" to "ES").map { (key, iso) -> CountryItemDto("id-$key", key, mapKey = key, isoAlpha2 = iso) })
                "getTravellerSettings" -> io.tripventory.shared.countryprofile.TravellerSettingsDto(homeCountryKey = "POL")
                "travelAnalyticsItems" -> TravelAnalyticsItemsDto(if ((args[0] as TravelAnalyticsPeriodRequest).year == null) emptyList() else listOf("POL", "ESP").map {
                    TravelAnalyticsItemDto("COUNTRY", "NEW", entityId = "id-$it", stays = 2, staysAtLeast = false, firstDay = "2026-01-05", lastDay = "2026-12-20", visits = visits("2026-01-05", "2026-12-20")) })
                else -> throw UnsupportedOperationException(method.name)
            }
        } as TravelDataApi
        assertEquals(listOf("ESP"), loadYearMap(api, 2026, 2027).repeats.map { it.key })
    }

    @Test fun theCountriesComeFromTheAnalyticsInAFewReads() = runBlocking {
        val calls = mutableListOf<String>()
        val history = loadYearMap(api(calls = calls), 2026, 2027)
        assertEquals(listOf("JPN", "ITA", "PER"), history.countries.filter { it.status.inYear }.map { it.key })
        assertEquals(listOf(2, 4, 1), listOf(history.newCount, history.total, history.undated))
        assertTrue(history.totalAtLeast && history.countries.none { it.key == "CUB" })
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

    /** Words of the whole poster in every language, at the narrowest and the widest figures: inside the room that Reels leaves, without an ellipsis, and apart. */
    @Test fun thePosterFitsEveryLanguageAndEveryFigure() {
        for (locale in YearMapFilmFile.LOCALES) for ((new, year, total) in listOf(Triple(1, 2, 3), Triple(2, 3, 23), Triple(1, 1, 2), Triple(5, 12, 22), Triple(12, 22, 101), Triple(20, 23, 133), Triple(133, 133, 154), Triple(0, 5, 5))) {
            for (atLeast in listOf(false, true)) {
                val film = YearMapFilmData(2026, inYear = year, newCount = new, total = total, totalAtLeast = atLeast, figuresOnly = true)
                YearMapFrameSource(YearMapFilmFile(locale = locale, film = film), 540, 960, workers = 1).use { s ->
                    val boxes = s.posterBoxes()
                    assertEquals(1 + (if (new > 0 && year > 1) 1 else 0) + (if (total > year) 1 else 0), boxes.size, "$locale $new/$year/$total")
                    for (box in boxes) assertTrue(box.left >= 150f && box.right <= 930f && box.bottom <= 1425f, "$locale $new/$year/$total $box")
                    for (i in boxes.indices) for (j in 0 until i) assertFalse(boxes[i].overlaps(boxes[j]), "$locale $new/$year/$total ${boxes[i]} ${boxes[j]}")
                    val all = boxes.minOf { it.left } to boxes.maxOf { it.right }
                    assertEquals(540f, (all.first + all.second) / 2, 45f, "$locale $new/$year/$total stands in the middle")
                }
            }
        }
    }

    /** The profile cuts a cover to 4:5 around its middle, from 285 to 1635. Nothing bright may stand on that line or outside it. */
    @Test fun aCoverCutToFourByFiveLosesNoWord() {
        source(demo, 540).use { s ->
            val p = s.picture((s.script.timeline.closeMicros * 60 / 1_000_000).toInt() - 30)
            val brightest = { y: Int -> (0 until 540).maxOf { x -> p[(y * 540 + x) * 4].toInt() and 255 } }
            for (y in (0..146) + (813 until 960)) assertTrue(brightest(y) < 120, "row ${y * 2}")
            assertTrue((150..215).any { brightest(it) > 230 }, "the year")
        }
    }

    private fun luminance(rgb: Int): Double = listOf(16, 8, 0).map { ((rgb shr it) and 255) / 255.0 }.map { if (it <= 0.04045) it / 12.92 else Math.pow((it + 0.055) / 1.055, 2.4) }.let { 0.2126 * it[0] + 0.7152 * it[1] + 0.0722 * it[2] }
    private fun contrast(a: Int, b: Int): Double { val (x, y) = listOf(luminance(a), luminance(b)).sorted(); return (y + 0.05) / (x + 0.05) }

    /** Measured in the finished picture, with its light and shades, not between the values of the palette. */
    @Test fun kindsOfCountriesAndWordsStandApartInThePicture() {
        source(YearMapFixture.uncertain.film(open), 1080).use { s ->
            val n = (s.script.timeline.moments[1].endMicros * 60 / 1_000_000).toInt() - 20
            val matrix = s.script.camera(s.script.timeline.microsAt(n)).matrix()
            val p = s.picture(n)
            fun at(x: Int, y: Int) = (y * 1080 + x).let { i -> ((p[i * 4].toInt() and 255) shl 16) or ((p[i * 4 + 1].toInt() and 255) shl 8) or (p[i * 4 + 2].toInt() and 255) }
            fun place(lon: Double, lat: Double) = matrix.map(YearMapProjection.point(s.script.geometry.relative(lon), lat)).let { at(it.x.toInt(), it.y.toInt()) }
            val spain = place(-3.7, 40.4); val portugal = place(-8.0, 40.2); val algeria = place(3.0, 35.0); val sea = place(4.5, 39.0 - 1.2)
            println("CONTRAST visited/earlier ${contrast(spain, portugal)} earlier/land ${contrast(portugal, algeria)} land/sea ${contrast(algeria, sea)}")
            assertTrue(contrast(spain, portugal) > 3, "a visit of the year and the past")
            assertTrue(contrast(portugal, algeria) > 1.45, "the past and land without a visit")
            assertTrue(contrast(algeria, sea) > 1.2, "land and sea; the coast has a line of its own")
            // The palette itself: a return and a first visit differ in a grey copy from the past and from each other.
            fun rgb(c: androidx.compose.ui.graphics.Color) = ((c.red * 255).toInt() shl 16) or ((c.green * 255).toInt() shl 8) or (c.blue * 255).toInt()
            val c = io.tripventory.compose.wrapped.YearMapPalette
            println("CONTRAST return/earlier ${contrast(rgb(c.returning), rgb(c.earlier))} new/return ${contrast(rgb(c.fresh), rgb(c.returning))} edge/return ${contrast(rgb(c.returningEdge), rgb(c.returning))} quiet/ink ${contrast(rgb(c.quietType), rgb(c.ink))}")
            assertTrue(contrast(rgb(c.returning), rgb(c.earlier)) > 1.9 && contrast(rgb(c.fresh), rgb(c.returning)) > 1.5)
            assertTrue(contrast(rgb(c.returningEdge), rgb(c.earlier)) > 3, "the edge of a return stays visible beside the past")
            for (word in listOf(c.type, c.quietType, c.fresh, c.returning, c.milestone)) assertTrue(contrast(rgb(word), rgb(c.ocean)) > 4.5)
        }
    }

    @Test fun aYearInOneRegionEndsOnTheRegionAndTheOthersOnTheWorld() {
        source(YearMapFixture.europe.film(open)).use { s ->
            assertTrue(s.script.regional && s.script.poster.scale > 2.2 * s.script.world.scale)
            // The world is shown in between.
            assertEquals(s.script.world.scale, s.script.camera(s.script.timeline.overviewMicros + 1_100_000).scale, 1e-6)
            for (c in s.script.film.visited) assertTrue(s.script.poster.matrix().map(s.script.geometry.lands.getValue(c.key).center).let { it.x in 120f..960f && it.y in 540f..925f })
        }
        source(demo).use { s -> assertFalse(s.script.regional); assertEquals(s.script.world, s.script.poster) }
        source(YearMapFixture.europe.film(YearMapPrivacy(figuresOnly = true))).use { s -> assertFalse(s.script.regional, "figures only must not tell that the year stayed in one region") }
    }

    @Test fun aLostConnectionKeepsAFilmAndARefusalDoesNot() = runBlocking {
        val shelf = YearMapShelf()
        assertEquals(null to true, shelf.load(2026) { throw java.io.IOException("offline") })
        assertEquals(YearMapFixture.demo to false, shelf.load(2026) { YearMapFixture.demo })
        assertEquals(YearMapFixture.demo to true, shelf.load(2026) { throw java.io.IOException("offline") })
        assertEquals(null to true, shelf.load(2025) { throw java.io.IOException("offline") })
        assertEquals(YearMapFixture.demo to true, shelf.load(2026) { throw io.tripventory.compose.apiCallException(503, "") })
        assertEquals(null to true, shelf.load(2026) { throw io.tripventory.compose.apiCallException(403, "") })
        assertEquals(null, shelf[2026])
    }
}
