package io.tripventory.compose.wrapped.film

import io.tripventory.shared.domain.wrapped.TravelFilmLeg
import io.tripventory.shared.domain.wrapped.TravelFilmKind
import io.tripventory.shared.domain.wrapped.TravelFilmCraft
import io.tripventory.compose.globe.GlobeVehicleShape
import androidx.compose.ui.geometry.Size
import io.tripventory.compose.globe.GlobeArc
import io.tripventory.compose.globe.GlobeVector
import io.tripventory.compose.motion.host.TravelFilmFrameSource
import io.tripventory.shared.domain.wrapped.TravelFilmData
import io.tripventory.shared.domain.wrapped.TravelFilmFile
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import io.tripventory.shared.domain.wrapped.TravelFilmPoint
import io.tripventory.shared.domain.wrapped.TravelFilmTimeline
import kotlin.math.abs
import io.tripventory.compose.globe.GlobeTravellerKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TravelFilmPictureTest {
    private val fixture = TravelFilmFixture
    private val size = Size(360f, 640f)

    private fun source(film: TravelFilmData, width: Int = 90, output: TravelFilmOutput = TravelFilmOutput(motionBlur = false), workers: Int = 2) =
        TravelFilmFrameSource(TravelFilmFile(locale = "pl", film = film, output = output), width, width * 16 / 9, workers = workers)
    private fun TravelFilmFrameSource.picture(n: Int) = ByteArray(width * height * 4).also { frame(n, it) }

    @Test
    fun arcsCrossTheDateLineTheShortWayAndRepeatsFanOut() {
        val from = checkNotNull(fixture.HNL.vector())
        val to = checkNotNull(fixture.AKL.vector())
        val arc = GlobeArc.between(from, to)
        assertEquals(GlobeVector.angle(from, to), arc.angle, 1e-9)
        assertTrue(arc.points.zipWithNext().all { (a, b) -> GlobeVector.angle(a, b) < 0.05 })
        assertTrue(arc.points.all { it.length >= 1.0 })
        assertTrue(GlobeArc.between(from, to, lift = 1.16).at(0.5).length > arc.at(0.5).length)
        assertTrue(GlobeVector.angle(arc.at(0.0), from) < 1e-6 && GlobeVector.angle(arc.at(1.0), to) < 1e-6)
        assertEquals(0, arc.until(0.0).size)
        assertEquals(arc.points, arc.until(1.0))
        assertTrue(GlobeVector.angle(arc.until(0.37).last(), arc.at(0.37)) < 1e-9)
    }

    @Test
    fun flightsAvoidClosedAirspaceAndRecordedFerriesStayOnTheWater() {
        val leg = fixture.flight(fixture.WAW, fixture.TBS)
        val ground = leg.track.map { GlobeVector.of(it.latitude, it.longitude) }
        val arc = GlobeArc.along(ground)
        assertTrue(ground.size > 2)
        // The raised line stands exactly above the estimate of the flight maps, bends included.
        for (point in ground) assertTrue(arc.points.any { GlobeVector.angle(it, point) < 1e-6 })
        val kyiv = GlobeVector.of(50.45, 30.52)
        val dnipro = GlobeVector.of(48.46, 35.04)
        assertTrue(arc.points.none { GlobeVector.angle(it, kyiv) < 0.04 || GlobeVector.angle(it, dnipro) < 0.04 })
        assertTrue(GlobeArc.between(checkNotNull(leg.from.vector()), checkNotNull(leg.to.vector())).points.any { GlobeVector.angle(it, dnipro) < 0.05 },
            "The direct line would cross Ukraine.")
        val ferry = GlobeArc.recorded(fixture.recordedFerry.track.map { GlobeVector.of(it.latitude, it.longitude) })
        assertTrue(ferry.points.all { it.length < 1.002 })
        assertEquals(fixture.recordedFerry.track.size, ferry.points.size)
    }

    @Test
    fun theCameraNeverStopsJumpsOrLosesTheTraveller() {
        val script = TravelFilmScript(fixture.year)
        val timeline = script.timeline
        val poses = List(timeline.totalFrames) { script.camera.poseAt(timeline.microsAt(it).toDouble()) }
        val first = timeline.beats.first().startMicros * 60 / 1_000_000
        val last = timeline.journeyEndMicros * 60 / 1_000_000
        poses.zipWithNext().forEachIndexed { n, (a, b) ->
            val move = GlobeVector.angle(a.target, b.target)
            assertTrue(move < 0.09, "Frame $n jumps by $move")
            assertTrue(b.range / a.range in 0.9..1.1, "Frame $n zooms by ${b.range / a.range}")
            if (n in first..last) assertTrue(move + abs(b.range / a.range - 1) + abs(b.headingDegrees - a.headingDegrees) / 57 > 1e-5, "Frame $n stands still")
        }
        // Reading between two frames, as the other frame rate and the shutter do, stays between them.
        val between = script.camera.poseAt(5_008_333.0)
        assertTrue(GlobeVector.angle(between.target, poses[300].target) <= GlobeVector.angle(poses[301].target, poses[300].target) + 1e-9)
        fixture.year.legs.forEachIndexed { i, leg ->
            if (!leg.hasRoute) return@forEachIndexed
            val beat = timeline.beats[i]
            for (micros in listOf((beat.startMicros + beat.endMicros) / 2, beat.endMicros)) {
                val traveller = assertNotNull(script.layerAt(micros, reduced = false).traveller)
                val view = script.view(size, micros, reduced = false)
                val at = assertNotNull(view.project(traveller.position))
                assertTrue(view.isVisible(traveller.position) && at.x in 0f..size.width && at.y in 0f..size.height, "Leg $i leaves the picture: $at")
            }
        }
    }

    @Test
    fun routesStayAndMissingOnesAreNeverDrawn() {
        val script = TravelFilmScript(fixture.year)
        val end = script.layerAt(script.timeline.totalMicros - 1, reduced = false)
        assertEquals(fixture.year.legs.count { it.hasRoute }, end.arcs.size)
        assertEquals(0f, end.traveller?.alpha ?: 0f)
        for (beat in script.timeline.beats) {
            val layer = script.layerAt((beat.startMicros + beat.endMicros) / 2, reduced = false)
            assertEquals(fixture.year.legs.take(beat.index).count { it.hasRoute }, layer.arcs.size)
            assertEquals(beat.leg.hasRoute, layer.active != null)
            val still = script.layerAt(beat.startMicros, reduced = true)
            assertTrue(still.traveller == null && still.active == null && still.pulses.isEmpty())
        }
        val withheld = TravelFilmScript(TravelFilmData(2026, listOf(fixture.flight(fixture.KRK, fixture.FRA).copy(routeWithheld = true))))
        assertTrue(withheld.layerAt(withheld.timeline.totalMicros - 1, false).arcs.isEmpty())
    }

    @Test
    fun everyJourneyHasItsOwnVehicleAndLine() {
        val film = TravelFilmData(2026, listOf(fixture.flight(fixture.KRK, fixture.FRA), fixture.drive(fixture.KRK, fixture.WAW), fixture.helicopter(fixture.WLG, fixture.PCN), fixture.ferry(fixture.PCN, fixture.WLG)))
        val script = TravelFilmScript(film)
        fun layer(i: Int) = script.timeline.beats[i].let { script.layerAt((it.startMicros + it.endMicros) / 2, reduced = false) }
        assertEquals(listOf(GlobeTravellerKind.PLANE, GlobeTravellerKind.CAR, GlobeTravellerKind.HELICOPTER, GlobeTravellerKind.CATAMARAN), film.legs.indices.map { layer(it).traveller?.kind })
        // On the road and at sea the line stays on the ground and says by its dashes that only the ends are known.
        assertEquals(listOf(false, true, false, true), film.legs.indices.map { layer(it).active?.dashed })
        assertTrue(checkNotNull(layer(1).active).points.all { it.length < 1.002 } && checkNotNull(layer(2).active).points.any { it.length > 1.0015001 })
        val (first, second) = script.timeline.beats[2].let { listOf(it.startMicros + 200_000, it.startMicros + 300_000) }.map { checkNotNull(script.layerAt(it, reduced = false).traveller).rotor }
        assertTrue(first != second, "The rotor turns.")
        val times = script.timeline.beats.map { it.endMicros - it.startMicros }
        assertEquals(times[3], times[2], "A ferry and a helicopter share one pace.")
    }

    @Test
    fun everyClassOfCraftHasItsOwnSilhouette() {
        fun shown(leg: TravelFilmLeg) = TravelFilmScript(TravelFilmData(2026, listOf(leg))).let { s -> s.layerAt(s.timeline.beats.single().let { (it.startMicros + it.endMicros) / 2 }, reduced = false).traveller?.kind }
        val flight = fixture.flight(fixture.KRK, fixture.WAW)
        val ferry = fixture.ferry(fixture.WLG, fixture.PCN)
        val ride = fixture.drive(fixture.KRK, fixture.WAW).copy(kind = TravelFilmKind.MOTORCYCLE)
        val kinds = TravelFilmCraft.entries.map { shown((if (it.kind == TravelFilmKind.FLIGHT) flight else ferry).copy(craft = it)) } + shown(ride)
        assertEquals(listOf(GlobeTravellerKind.LIGHT_PLANE, GlobeTravellerKind.TURBOPROP, GlobeTravellerKind.PLANE, GlobeTravellerKind.WIDE_PLANE,
            GlobeTravellerKind.BOAT, GlobeTravellerKind.CATAMARAN, GlobeTravellerKind.SHIP, GlobeTravellerKind.MOTORCYCLE), kinds)
        assertEquals(GlobeTravellerKind.WIDE_PLANE, shown(fixture.flight(fixture.LHR, fixture.LAX)), "A long flight without a known type.")
        for (kind in GlobeTravellerKind.entries) assertTrue(GlobeVehicleShape.of(kind).body.all { it in -1f..1f })
    }

    @Test
    fun theCameraDivesToAHelicopterAndKeepsBothShores() {
        fun place(name: String, lat: Double, lon: Double) = TravelFilmPoint(name, "Seychelles", "SYC", null, null, lat, lon)
        val west = place("West", -4.67, 55.52)
        val east = place("East", -4.36, 55.83)
        val script = TravelFilmScript(TravelFilmData(2026, listOf(fixture.flight(fixture.DOH, west), fixture.helicopter(west, east), fixture.helicopter(east, west), fixture.flight(west, fixture.DOH))))
        assertTrue(script.nearGround)
        assertFalse(TravelFilmScript(TravelFilmData(2026, listOf(fixture.flight(fixture.KRK, fixture.FRA)))).nearGround)
        val ride = script.timeline.beats[1]
        val length = ride.endMicros - ride.startMicros
        val low = script.view(size, ride.startMicros + length * 2 / 3, reduced = false)
        assertTrue(low.pose.range < 0.03, "Only ${low.pose.range}")
        val shores = listOf(west, east).map { assertNotNull(low.project(checkNotNull(it.vector()))) }
        assertTrue(shores.all { it.x in 0f..size.width && it.y in 0f..size.height })
        assertTrue((shores[0] - shores[1]).getDistance() > size.width * 0.3f, "The islands stand apart: $shores")
        val poses = List(script.timeline.totalFrames) { script.camera.poseAt(script.timeline.microsAt(it).toDouble()) }
        poses.zipWithNext().forEachIndexed { n, (a, b) ->
            assertTrue(b.range / a.range in 0.9..1.1, "Frame $n zooms by ${b.range / a.range}")
            assertTrue(GlobeVector.angle(a.target, b.target) < 0.09, "Frame $n jumps")
        }
    }

    @Test
    fun aFerryBetweenTwoLongFlightsIsSeenFromClose() {
        fun place(name: String, key: String, lat: Double, lon: Double) = TravelFilmPoint(name, key, key, null, null, lat, lon)
        val south = place("South", "ARG", -34.60, -58.37)
        val north = place("North", "URY", -34.47, -57.85)
        val script = TravelFilmScript(TravelFilmData(2026, listOf(fixture.flight(fixture.GRU, south), fixture.ferry(south, north), fixture.ferry(north, south), fixture.flight(south, fixture.GRU))))
        for (beat in script.timeline.beats.subList(1, 3)) {
            val view = script.view(size, (beat.startMicros + beat.endMicros) / 2, reduced = false)
            val (a, b) = listOf(south, north).map { assertNotNull(view.project(checkNotNull(it.vector()))) }
            assertTrue((a - b).getDistance() > size.width * 0.25f, "The shores stand apart: $a, $b")
        }
    }

    @Test
    fun aFrameDependsOnlyOnItsMoment() {
        val film = TravelFilmData(2026, listOf(fixture.flight(fixture.KRK, fixture.FRA), fixture.recordedFerry))
        val blurred = TravelFilmOutput()
        val a = source(film, output = blurred, workers = 1).use { s -> listOf(0, 110, 111, 250).map { n -> s.picture(n) } }
        val b = source(film, output = blurred, workers = 3).use { s -> listOf(250, 111, 110, 0).map { n -> s.picture(n) }.reversed() }
        for (i in a.indices) assertContentEquals(a[i], b[i])
        // The 30 fps film shows every second moment of the 60 fps one, not an average of two.
        val sharp = source(film).use { it.picture(220) }
        val half = source(film, output = TravelFilmOutput(fps = 30, motionBlur = false)).use { s ->
            assertEquals(TravelFilmTimeline(film).frames(30), s.frameCount)
            s.picture(110)
        }
        assertContentEquals(sharp, half)
        assertFalse(sharp.contentEquals(source(film, output = blurred).use { it.picture(220) }), "The camera moves here, so the blur must show.")
    }

    @Test
    fun blurFollowsTheGroundAndLeavesAStillPictureAlone() {
        val script = TravelFilmScript(TravelFilmData(2026, listOf(fixture.flight(fixture.KRK, fixture.FRA))))
        val width = 180
        val height = 320
        val lines = ByteArray(width * height * 4) { i -> if (i % 4 == 3 || (i / 4 % width) % 20 < 2) -1 else 0 }
        fun view(degrees: Double) = io.tripventory.compose.globe.GlobeView(script.camera.poseAt(3_000_000.0).let {
            it.copy(target = GlobeVector.rotate(GlobeVector.of(0.0, 0.0), GlobeVector.NORTH, degrees * GlobeVector.RAD), headingDegrees = 0.0, tiltDegrees = 0.0)
        }, Size(width.toFloat(), height.toFloat()))
        val blur = io.tripventory.compose.motion.host.CameraMotionBlur(width, height)
        assertTrue(lines === blur.apply(lines, view(0.0), view(0.0), view(0.0)))
        val soft = blur.apply(lines, view(-0.5), view(0.0), view(0.5))
        val middle = height / 2 * width * 4
        val columns = (5 until width - 5).map { soft[middle + it * 4].toInt() and 255 }
        assertTrue(columns.max() < 250 && columns.count { it > 20 } > (5 until width - 5).count { it % 20 < 2 } * 3 / 2, "Vertical lines widen: $columns")
        // Linear light: the energy of the picture stays the same.
        fun light(p: ByteArray) = (0 until width).sumOf { x -> ((p[middle + x * 4].toInt() and 255) / 255.0).let { Math.pow(it, 2.2) } }
        assertEquals(1.0, light(soft) / light(lines), 0.12)
    }

    @Test
    fun everyKindOfYearCanBeDrawn() {
        val unknown = TravelFilmPoint.UNKNOWN
        val films = mapOf(
            "one leg" to listOf(fixture.flight(fixture.KRK, fixture.FRA)),
            "ferries" to listOf(fixture.ferry(fixture.WLG, fixture.PCN), fixture.recordedFerry),
            "drives and helicopters" to listOf(fixture.drive(fixture.KRK, fixture.WAW), fixture.helicopter(fixture.WLG, fixture.PCN)),
            "nothing known" to listOf(fixture.flight(unknown, unknown)),
            "same airport" to listOf(fixture.flight(fixture.KRK, fixture.KRK)),
            "a very full year" to List(400) { if (it % 2 == 0) fixture.flight(fixture.KRK, fixture.FRA) else fixture.flight(fixture.FRA, fixture.KRK) },
        )
        for ((name, legs) in films) source(TravelFilmData(2026, legs), width = 54).use { s ->
            for (n in listOf(0, 100, s.frameCount / 2, s.frameCount - 1)) {
                val picture = s.picture(n)
                assertTrue(picture.toSet().size > 20, "$name, frame $n is empty")
            }
            assertTrue(s.frameCount <= 3_600, name)
        }
    }
}
