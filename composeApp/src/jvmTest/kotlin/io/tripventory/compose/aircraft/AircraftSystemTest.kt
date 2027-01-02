package io.tripventory.compose.aircraft

import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.resources.readBundledResourceBytesSyncOrNull
import io.tripventory.compose.wrapped.film.TravelFilmFixture
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.domain.wrapped.TravelFilmAircraft
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.resources.Utf8Properties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class AircraftSystemTest {
    private val studio = AircraftGallery.run { ready(); studio }
    private val catalogue = studio.catalogue
    private fun type(code: String) = assertNotNull(studio.resolver.type(code), code)
    private fun properties(name: String) = Utf8Properties.parseStrict(checkNotNull(readBundledResourceBytesSyncOrNull("files/catalogue/$name.properties")).decodeToString())

    // region Types

    @Test
    fun everyAircraftOfTheAppHasItsOwnGeometry() {
        val icao = properties("aircraft-icao").keys
        assertTrue(icao.size > 100)
        assertEquals(emptyList(), icao.filter { studio.resolver.type(it) == null }, "ICAO types without geometry")
        val iata = properties("aircraft-types").keys
        assertEquals(emptyList(), iata.filter { studio.resolver.type(it) == null }, "IATA types without geometry")
        for (type in catalogue.types.all) assertTrue(type.airframe in catalogue.airframes, type.icao)
        println("COVERAGE icao=${icao.size} iata=${iata.size} types=${catalogue.types.all.size} airframes=${catalogue.airframes.size - 1} families=${catalogue.airframes.values.filter { !it.finOnly }.map { it.family }.toSet().size}")
    }

    @Test
    fun namesCodesAndUnknownVariantsLeadToTheRightFamily() {
        for ((text, icao) in mapOf("a20n" to "A20N", " B738 " to "B738", "32N" to "A20N", "788" to "B788", "Airbus A380" to "A388", "Boeing 747-8" to "B748", "737-800 winglets" to "B738"))
            assertEquals(icao, studio.resolver.type(text)?.icao, text)
        assertEquals("A350", catalogue.airframes.getValue(type("A35Z").airframe).family, "A variant that does not exist yet")
        assertEquals("B787", catalogue.airframes.getValue(type("B78Z").airframe).family)
        for (text in listOf(null, "", "ZZZZ", "DEMO-AIRCRAFT", "unknown", "12", "Airbus")) assertNull(studio.resolver.type(text), "$text")
    }

    @Test
    fun everyAirframeIsSoundAtEveryLevelOfDetail() {
        val counts = List(4) { ArrayList<Pair<Int, String>>() }
        for (airframe in catalogue.airframes.values) {
            var before = 0
            for (detail in 0..3) {
                val mesh = AircraftGeometry.build(airframe, detail)
                val id = "${airframe.id}:$detail"
                assertTrue(mesh.triangleCount >= before, id)
                if (!airframe.finOnly) counts[detail] += mesh.triangleCount to airframe.id
                before = mesh.triangleCount
                assertTrue(mesh.vertices.all { it.isFinite() }, id)
                assertEquals(mesh.triangleCount * 3, mesh.indices.size)
                assertTrue(mesh.indices.all { (it.toInt() and 0xffff) < mesh.vertexCount }, id)
                // The two skins of the fin look outwards, so a word on it cannot be seen through from behind.
                for (t in mesh.parts.indices) if (mesh.parts[t].toInt() and AircraftPart.MASK == AircraftPart.FIN) {
                    val side = if (mesh.parts[t].toInt() and AircraftPart.LEFT != 0) -1 else 1
                    val normal = (0..2).sumOf { mesh.vertices[(mesh.indices[t * 3 + it].toInt() and 0xffff) * AircraftMesh.STRIDE + 3].toDouble() }
                    assertTrue(normal * side > -0.4, "$id: a skin of the fin looks inwards")
                }
            }
        }
        for ((detail, all) in counts.withIndex()) {
            val sorted = all.sortedBy { it.first }
            println("COVERAGE triangles detail=$detail least=${sorted.first()} median=${sorted[sorted.size / 2]} most=${sorted.takeLast(4)}")
            assertTrue(sorted.last().first <= AircraftMesh.BUDGET[detail], "detail $detail: ${sorted.last()}")
            assertTrue(sorted[sorted.size / 2].first <= intArrayOf(500, 2_000, 6_000, 15_000)[detail], "detail $detail: half of the airframes should stay below the target")
        }
    }

    /** The table holds published numbers and the differences between variants. The laws must give back what the makers publish. */
    @Test
    fun theLawsOfProportionGiveThePublishedAircraft() {
        fun airframe(id: String) = catalogue.airframes.getValue(id)
        for ((id, length) in mapOf("a318" to 31.44f, "a319n" to 33.84f, "a321n" to 44.51f, "a35k" to 73.8f, "b734" to 36.4f, "b738" to 39.47f, "b38m" to 39.47f, "b788" to 56.72f, "b789" to 62.81f, "b77w" to 73.86f, "a320" to 37.57f, "e190" to 36.24f, "e295" to 41.6f, "cr9" to 36.34f, "b73g" to 33.63f, "b3xm" to 43.8f, "b753" to 54.43f, "b773" to 73.86f, "b78x" to 68.3f, "cr7" to 32.5f))
            assertEquals(length, AircraftGeometry.build(airframe(id), 1).let { mesh -> (0 until mesh.vertexCount).maxOf { mesh.vertices[it * AircraftMesh.STRIDE + 1] } }, length * 0.012f, "$id: length over all")
        for ((id, area) in mapOf("a359" to 442f, "b744" to 525f, "cr2" to 48.35f, "at72" to 61f, "dh8d" to 63.1f, "c208" to 26f)) {
            val a = airframe(id)
            val kink = a.kinkAt * a.halfSpan
            val built = 2 * (a.wingRoot * a.rootChord + (kink - a.wingRoot) * (a.rootChord + a.kinkChord) / 2 + (a.halfSpan - kink) * (a.kinkChord + a.tipChord) / 2)
            assertEquals(area, built, area * 0.01f, "$id: wing area")
        }
        // Stations in metres from the airport planning documents of the makers: doors, and the intakes of the engines.
        for ((id, doors) in mapOf("b738" to listOf(5.03f, 31.88f), "b38h" to listOf(5.03f, 25.2f, 31.88f), "b788" to listOf(6.3f, 15.32f, 32.39f, 43.56f), "b78x" to listOf(6.3f, 21.41f, 38.48f, 55.14f)))
            doors.forEachIndexed { i, y -> assertEquals(y, airframe(id).let { it.doors[i] * it.length }, 0.15f, "$id: door ${i + 1}") }
        assertEquals("b38h", studio.resolver.of(type("B38M"), "ryanair")!!.airframe.id)
        assertEquals("b38m", studio.resolver.of(type("B38M"), "lot-polish-airlines")!!.airframe.id)
        val table = checkNotNull(readBundledResourceBytesSyncOrNull("files/aircraft/airframes.tsv")).size
        println("COVERAGE airframe table=$table bytes")
        assertTrue(table < 27_000, "The table of airframes grew to $table bytes: does a new row repeat what a law gives?")
    }

    // endregion
    // region Liveries

    @Test
    fun everyAirlineOfTheAppHasItsColours() = runBlocking {
        val airlines = FlightReferenceNames.carriers()
        val looks = airlines.associate { it.slug to studio.resolver.of(type("A320"), it.slug)!! }
        val counts = looks.values.groupingBy { it.livery.fidelity }.eachCount()
        println("COVERAGE airlines=${airlines.size} $counts rows=${catalogue.liveries.size} slugs=${catalogue.liveries.map { it.slug }.toSet().size} specials=${catalogue.specials.size}")
        val bundled = checkNotNull(readBundledResourceBytesSyncOrNull("files/catalogue/airline-artwork.tsv")).decodeToString().lines().map { it.substringBefore('\t') }.toSet()
        // Colours are never invented: only an airline whose mark is not in the app stays neutral.
        assertEquals(emptyList(), airlines.filter { looks.getValue(it.slug).livery.fidelity == LiveryFidelity.NEUTRAL && it.markSha in bundled }.map { it.slug })
        for ((slug, look) in looks) for (title in look.livery.titles) if (look.livery.fidelity == LiveryFidelity.COMPOSED)
            assertTrue(1.05f / (ProceduralLiveryGenerator.luminance(title.color) + 0.05f) > 3f, "$slug: the title cannot be read on white")
        val art = looks.values.mapNotNull { it.markSha }.toSet()
        assertTrue(art.size > 100)
    }

    @Test
    fun knownFleetsNameOnlyTypesAndAirlinesThatExist() = runBlocking {
        val slugs = FlightReferenceNames.carriers().map { it.slug }.toSet() + catalogue.liveries.map { it.slug }
        for (row in catalogue.liveries) for (code in row.fleet) assertNotNull(catalogue.types.icao(code), "${row.slug} $code")
        for (type in catalogue.types.all) for (slug in type.operators) assertTrue(slug in slugs, "${type.icao} $slug")
        for (special in catalogue.specials.values) { type(special.type); assertTrue(special.slug in slugs) }
    }

    @Test
    fun aLiveryFollowsTheDayOfTheFlight() {
        fun livery(airline: String, day: String) = studio.resolver.of(type("A320"), airline, LocalDate.parse(day))!!.livery.id
        assertNotEquals(livery("lufthansa", "2017-06-01"), livery("lufthansa", "2019-06-01"))
        assertEquals(livery("lufthansa", "2019-06-01"), livery("lufthansa", "2026-06-01"))
        assertNotEquals(livery("united-airlines", "2015-06-01"), livery("united-airlines", "2024-06-01"))
    }

    private fun flight(type: String? = "A320", registration: String? = null, seller: String? = null, operator: String? = null, number: String = "", day: String = "2024-05-01") =
        SavedFlightOption("f", number, "", "COMPLETED", departureZone = "UTC", arrivalZone = "UTC", scheduledDepartureLocal = "${day}T10:00", aircraftTypeCode = type,
            actualAircraftRegistration = registration, carrierCode = seller, routeOperatorCode = operator)
    private fun look(flight: SavedFlightOption) = AircraftFlights.appearance(studio, flight)

    @Test
    fun aCodeshareWearsTheColoursOfTheAirlineThatFlies() {
        assertEquals("lot-polish-airlines", look(flight(seller = "LH", operator = "LO", number = "LH5710"))?.livery?.airline)
        assertEquals("lufthansa", look(flight(seller = "LH", number = "LH100"))?.livery?.airline)
        assertEquals("ryanair", look(flight(type = "B738", number = "FR 1902"))?.livery?.airline, "A manual entry has only its number")
        assertEquals("lufthansa", look(flight(seller = "LH", operator = "QQQ", number = "LH100"))?.livery?.airline, "An operator nobody knows gives way to the seller")
    }

    @Test
    fun aSingleAirframeNeedsItsAirlineItsTypeAndItsTime() {
        fun fidelity(flight: SavedFlightOption) = look(flight)!!.livery.fidelity
        assertEquals(LiveryFidelity.AIRFRAME, fidelity(flight("B744", "G-BYGC", "BA", day = "2019-08-01")))
        assertEquals(LiveryFidelity.AIRLINE, fidelity(flight("B744", "G-BYGC", "BA", day = "2015-08-01")), "Before it was painted")
        assertEquals(LiveryFidelity.AIRLINE, fidelity(flight("A320", "G-BYGC", "BA", day = "2019-08-01")), "The recorded type contradicts the registration")
        assertEquals("ryanair", look(flight("B738", "VH-XZP", "FR"))!!.livery.airline, "The airline contradicts the registration")
        assertEquals("B744", look(flight(null, "G-BYGC", "BA", day = "2019-08-01"))!!.type?.icao, "The registration alone names the type")
    }

    @Test
    fun nothingIsClaimedAboutAnUnknownAircraft() {
        val tail = assertNotNull(look(flight(type = "DEMO-AIRCRAFT", seller = "LO")))
        assertTrue(tail.finOnly && tail.type == null)
        assertEquals("lot-polish-airlines", tail.livery.airline)
        assertEquals(LiveryFidelity.NEUTRAL, look(flight(type = "A320"))!!.livery.fidelity)
        assertNull(look(flight(type = null)))
        assertNull(look(flight(type = "ZZZZ", number = "??")))
    }

    // endregion
    // region Choice of representatives

    private fun flown(type: String?, airline: String?, date: String) = AircraftFlight(type?.let(::type), airline, date)

    @Test
    fun anAirlineIsShownWithTheAircraftItIsKnownFor() {
        val expected = mapOf("emirates" to "A388", "lot-polish-airlines" to "B788", "ryanair" to "B738", "wizz-air" to "A21N", "qatar-airways" to "A359", "easyjet" to "A320", "airbaltic" to "BCS3")
        for ((airline, icao) in expected) assertEquals(icao, studio.selector.typeFor(airline, emptyList())?.icao, airline)
        assertTrue(studio.selector.typeFor("lufthansa", emptyList())?.icao in setOf("B748", "A388"))
        val own = listOf(flown("B77W", "emirates", "2024-01-01"), flown("B77W", "emirates", "2023-01-01"), flown("A388", "emirates", "2025-01-01"), flown("A320", "ryanair", "2025-01-01"))
        assertEquals("B77W", studio.selector.typeFor("emirates", own)?.icao, "The traveller's own aircraft comes first")
    }

    @Test
    fun aModelIsShownWithTheAirlineOfTheTraveller() {
        val a320 = type("A320")
        val select = studio.selector
        assertEquals("easyjet", select.airlineFor(a320, listOf(flown("A320", "easyjet", "2020-01-01"), flown("A320", "easyjet", "2021-01-01"), flown("A320", "lufthansa", "2025-01-01"))))
        val tie = listOf(flown("A320", "easyjet", "2020-01-01"), flown("A320", "lufthansa", "2025-01-01"))
        assertEquals("lufthansa", select.airlineFor(a320, tie), "Without a favourite the last flight decides")
        for (order in listOf(tie, tie.reversed(), tie.shuffled())) assertEquals("lufthansa", select.airlineFor(a320, order))
        for (type in catalogue.types.all.filter { it.operators.size > 1 }) {
            val first = assertNotNull(select.airlineFor(type, emptyList()))
            assertTrue(first in type.operators && first == select.airlineFor(type, emptyList()))
            assertNotEquals(first, select.airlineFor(type, emptyList(), setOf(first)), "${type.icao}: neighbours should differ")
        }
        assertNull(select.airlineFor(AircraftType("XXXX", "a320", emptyList(), emptyList(), emptyList()), emptyList()), "Nobody is named without a known operator")
    }

    // endregion
    // region Drawing

    @Test
    fun wordsReadCorrectlyOnBothSides() {
        val mesh = AircraftGeometry.build(catalogue.airframes.getValue("a320"), 2)
        val livery = LiveryLanguage.parse("test", null, LiveryFidelity.NEUTRAL, "base FFFFFF")
        // Only the first half of the word carries ink.
        val half = AircraftDecal(8, 4, IntArray(32) { if (it % 8 < 4) 0xffffffff.toInt() else 0 })
        val paint = AircraftPaint(mesh, livery, listOf(PlacedDecal(half, 10f, 0.9f, 2f, 0.4f, 0x000000, null)), listOf(PlacedDecal(half, 33f, mesh.finRootZ + 2f, 1f, 0.5f, 0x000000, null)))
        fun dark(part: Int, y: Float, girth: Float, z: Float, x: Float): Boolean { paint.shade(part, y, girth, z, x, 0.02f); return paint.green < 0.3f }
        val girth = 0.29f
        for ((part, left) in listOf(AircraftPart.BODY to false, AircraftPart.BODY or AircraftPart.LEFT to true)) {
            val towardsNose = dark(part, 9f, girth, 0.86f, if (left) -1.7f else 1.7f); val towardsTail = dark(part, 11f, girth, 0.86f, if (left) -1.7f else 1.7f)
            assertEquals(left, towardsNose, "The first letter is nearer the nose on the left side only"); assertEquals(!left, towardsTail)
        }
        assertTrue(dark(AircraftPart.FIN or AircraftPart.LEFT, 32.6f, 0.4f, mesh.finRootZ + 2f, 0f) && !dark(AircraftPart.FIN or AircraftPart.LEFT, 33.4f, 0.5f, mesh.finRootZ + 2f, 0f))
        assertTrue(dark(AircraftPart.FIN, 33.4f, 0.5f, mesh.finRootZ + 2f, 0f) && !dark(AircraftPart.FIN, 32.6f, 0.4f, mesh.finRootZ + 2f, 0f))
    }

    @Test
    fun marksThatLookForwardFaceTheNoseAndEnginesReadOnBothFaces() {
        val mesh = AircraftGeometry.build(catalogue.airframes.getValue("a320"), 1)
        val livery = LiveryLanguage.parse("test", null, LiveryFidelity.NEUTRAL, "base FFFFFF; engine FFFFFF")
        val half = AircraftDecal(8, 4, IntArray(32) { if (it % 8 < 4) 0xffffffff.toInt() else 0 })
        val length = mesh.airframe.engines[0].length
        val paint = AircraftPaint(mesh, livery, listOf(PlacedDecal(half, 10f, 0.9f, 2f, 0.4f, 0x000000, null, facing = 1)), emptyList(),
            listOf(PlacedDecal(half, 0.4f * length, 0f, 0.2f * length, 0.3f, 0x000000, null)))
        fun dark(part: Int, u: Float, v: Float, w: Float, x: Float): Boolean { paint.shade(part, u, v, w, x, 0.02f); return paint.green < 0.3f }
        for ((part, x) in listOf(AircraftPart.BODY to 1.7f, AircraftPart.BODY or AircraftPart.LEFT to -1.7f)) {
            assertTrue(dark(part, 9f, 0.29f, 0.86f, x) && !dark(part, 11f, 0.29f, 0.86f, x), "The front of the mark is nearer the nose on both sides")
        }
        // A quarter of the way around is the right face of the cowl, three quarters the left one.
        assertTrue(dark(AircraftPart.COWL, 0.5f, 0.25f, 0f, 6f) && !dark(AircraftPart.COWL, 0.3f, 0.25f, 0f, 6f))
        assertTrue(dark(AircraftPart.COWL, 0.3f, 0.75f, 0f, 5f) && !dark(AircraftPart.COWL, 0.5f, 0.75f, 0f, 5f))
    }

    @Test
    fun picturesAreTransparentFillTheFrameAndNeverChange() {
        for (code in listOf("AT76", "A320", "A388", "C172")) {
            val look = studio.resolver.of(type(code), type(code).operators.firstOrNull())!!
            val one = AircraftGallery.pixels(look, 300, 140)
            assertContentEquals(one, AircraftGallery.pixels(look, 300, 140), code)
            fun solid(x: Int, y: Int) = one[y * 300 + x] ushr 24 > 128
            val columns = (0 until 300).filter { x -> (0 until 140).any { solid(x, it) } }
            val rows = (0 until 140).filter { y -> (0 until 300).any { solid(it, y) } }
            assertTrue(columns.first() > 0 && columns.last() < 299 && rows.first() > 0 && rows.last() < 139, "$code touches the edge")
            assertTrue(columns.size > 240 || rows.size > 115, "$code does not fill the frame")
            assertTrue(one.all { p -> val a = p ushr 24; (p shr 16 and 255) <= a && (p shr 8 and 255) <= a && (p and 255) <= a }, "$code is not premultiplied")
        }
    }

    @Test
    fun aThumbnailIsDrawnOnceSharedBoundedAndCancellable() = runBlocking<Unit> {
        AircraftThumbnails.clear()
        val looks = catalogue.types.all.take(60).map { studio.resolver.of(it, it.operators.firstOrNull())!! }.distinct()
        var before = AircraftThumbnails.drawn
        val same = List(6) { async { AircraftThumbnails.load(studio, looks[0], 240, 110) } }.awaitAll()
        assertEquals(1, AircraftThumbnails.drawn - before, "Six cards share one picture")
        assertTrue(same.all { it === same[0] })
        assertSame(same[0], AircraftThumbnails.cached(looks[0], 240, 110))
        before = AircraftThumbnails.drawn
        val first = async { AircraftThumbnails.load(studio, looks[1], 240, 110) }
        val gone = looks.drop(2).take(20).map { launch { AircraftThumbnails.load(studio, it, 240, 110) } }
        yield()
        gone.forEach { it.cancel(CancellationException("scrolled away")) }
        first.await()
        assertTrue(AircraftThumbnails.drawn - before <= 2, "Cards that left the screen are not drawn")
        for (look in looks) AircraftThumbnails.load(studio, look, 480, 220)
        assertTrue(AircraftThumbnails.bytes in 1..AircraftThumbnails.LIMIT_BYTES, "${AircraftThumbnails.bytes}")
        assertTrue(studio.bytes < 6_000_000, "Shared parts take ${studio.bytes} bytes")
        println("COVERAGE shared parts after ${looks.size} aircraft=${studio.bytes}")
        AircraftThumbnails.clear()
        studio.forget()
        assertEquals(0L, AircraftThumbnails.bytes)
        assertEquals(0, studio.bytes)
        assertNotNull(AircraftThumbnails.load(studio, looks[0], 240, 110), "It simply starts again")
    }

    @Test
    fun offlineBrowserKeepsCachedAircraftAndDoesNotCacheIncompleteNewPictures() = runBlocking<Unit> {
        val prior = OfflineMode.disconnected.value
        val known = studio.resolver.of(type("A320"), type("A320").operators.firstOrNull())!!
        val new = studio.resolver.of(type("B38M"), "lot-polish-airlines")!!
        assertNotNull(new.markSha)
        AircraftThumbnails.clear()
        try {
            OfflineMode.disconnected.value = false
            val cached = AircraftThumbnails.load(studio, known, 240, 110)
            val before = AircraftThumbnails.drawn
            studio.forget() // Preserve the cached bitmap, but make the branded vector genuinely cold.
            OfflineMode.disconnected.value = true
            assertSame(cached, AircraftThumbnails.load(studio, known, 240, 110))
            kotlin.test.assertFailsWith<CancellationException> { AircraftThumbnails.load(studio, new, 240, 110) }
            assertNull(AircraftThumbnails.cached(new, 240, 110))
            assertEquals(before, AircraftThumbnails.drawn)
            // Offline films may still render a meaningful silhouette without filling the thumbnail cache.
            val fallback = AircraftCast.prepare(studio, mapOf("offline" to new))
            assertEquals(1, fallback.size)
            assertNull(AircraftThumbnails.cached(new, 240, 110))
            OfflineMode.disconnected.value = false
            assertNotNull(AircraftThumbnails.load(studio, new, 240, 110))
            assertEquals(before + 1, AircraftThumbnails.drawn)
        } finally {
            OfflineMode.disconnected.value = prior
            AircraftThumbnails.clear()
        }
    }

    @Test
    fun aMovingAircraftIsRasterisedOnlyWhenItsAngleChanges() = runBlocking {
        val cast = AircraftCast.prepare(studio, mapOf("a" to studio.resolver.of(type("A320"), "easyjet")!!))
        val actor = cast.actors().getValue("a")
        repeat(100) { actor.picture(120, 30f + it * 0.0001f, 38f, 0f, 0f) }
        assertEquals(1, actor.drawn)
        repeat(20) { actor.picture(120, 30f + it, 38f, 0f, 0f) }
        assertEquals(20, actor.drawn)
        val other = cast.actors().getValue("a")
        fun pixels(a: AircraftActor) = IntArray(120 * 120).also { a.picture(120, 77f, 40f, 12f, 0f).readPixels(it)  }
        assertContentEquals(pixels(actor), pixels(other), "Two workers draw the same picture")
    }

    // endregion
    // region Film

    @Test
    fun aFilmFileCarriesOnlyTheTypeAndTheAirline() {
        val film = TravelFilmFixture.year.copy(legs = TravelFilmFixture.year.legs.map { if (it.kind == TravelFilmKind.FLIGHT) it.copy(aircraft = TravelFilmAircraft("A388", "emirates")) else it })
        val text = TravelFilmFile.encode("pl", film)
        assertEquals(film, TravelFilmFile.decode(text)?.film)
        assertNull(TravelFilmFile.decode(text.replace("\"A388\"", "\"A388 A6-EDA\"")))
        assertNull(TravelFilmFile.decode(text.replace("\"airline\":\"emirates\"", "\"airline\":\"emirates\",\"registration\":\"A6-EDA\"")))
        runBlocking {
            val cast = AircraftFlights.cast(studio, film)
            assertEquals(1, cast.size, "One aircraft for many flights")
            assertEquals(0, AircraftFlights.cast(studio, film.copy(legs = film.legs.map { it.copy(aircraft = it.aircraft?.copy(type = "ZZZZ")) })).size)
        }
        assertFalse(abs(film.legs.size) == 0)
    }

    // endregion

    /** Times on this machine, printed for the qualification record and never asserted. */
    @Test
    fun measure() = runBlocking {
        if (System.getenv("TRIPVENTORY_AIRCRAFT_MEASURE").isNullOrBlank()) return@runBlocking
        val raster = AircraftRasterizer()
        fun median(n: Int, block: (Int) -> Unit) = List(n) { i -> kotlin.time.measureTime { block(i) }.inWholeMicroseconds / 1000.0 }.drop(n / 3).sorted().let { "median ${it[it.size / 2]} ms, worst ${it.last()} ms" }
        for (detail in 0..3) println("MEASURE geometry detail=$detail A388 ${median(40) { AircraftGeometry.build(catalogue.airframes.getValue("a388"), detail) }}")
        for ((name, w, h) in listOf(Triple("card 1x", 236, 112), Triple("card 2x", 472, 224), Triple("card 3x", 708, 336), Triple("stage", 1080, 526))) for (code in listOf("A320", "A388", "AT76")) {
            val look = studio.resolver.of(type(code), type(code).operators.first())!!
            val pixels = IntArray(w * h)
            for (samples in listOf(1, 2)) println("MEASURE $name $code ${w}x$h samples=$samples ${median(45) { i -> runBlocking { AircraftThumbnails.draw(studio, raster, look, AircraftView.orbit(27f + i, 11f), pixels, w, h, samples) } }}")
        }
        val actor = AircraftCast.prepare(studio, mapOf("a" to studio.resolver.of(type("A320"), "easyjet")!!)).actors().getValue("a")
        for (side in listOf(140, 216, 432)) println("MEASURE film aircraft side=$side ${median(60) { actor.picture(side, it * 3f, 38f, 0f, 0f) }}")
        println("MEASURE raster buffers=${raster.bytes} shared parts=${studio.bytes}")
        val runtime = Runtime.getRuntime()
        System.gc(); val before = runtime.totalMemory() - runtime.freeMemory()
        repeat(300) { i -> val type = catalogue.types.all[i % catalogue.types.all.size]; AircraftThumbnails.load(studio, studio.resolver.of(type, type.operators.firstOrNull())!!, 472, 224) }
        System.gc(); println("MEASURE heap growth after 300 cards=${(runtime.totalMemory() - runtime.freeMemory() - before) / 1024} KiB thumbnails=${AircraftThumbnails.bytes / 1024} KiB")
    }

    @Test
    fun smallAirlinesOutsideTheReferenceAreFoundByCodeAndName() {
        val old = LocalDate(2015, 5, 1)
        assertEquals("liat", catalogue.historicSlug("LI", "LIAT", old))
        assertNull(catalogue.historicSlug("LI", "LIAT", LocalDate(2026, 5, 1)))
        assertEquals("caribbean-airlines", catalogue.historicSlug("BW", "Caribbean Airlines", old))
        assertEquals("cayman-airways", catalogue.historicSlug("KX", "Cayman Airways", old))
        assertEquals("air-antilles", catalogue.historicSlug("3S", "Air Antilles", old))
        assertNull(catalogue.historicSlug("BW", "Another Carrier", old))
    }
}
