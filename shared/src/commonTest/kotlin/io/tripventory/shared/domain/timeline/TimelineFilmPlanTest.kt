package io.tripventory.shared.domain.timeline

import io.tripventory.shared.domain.timeline.TimelineWorld.at
import io.tripventory.shared.domain.timeline.TimelineWorld.back
import io.tripventory.shared.domain.timeline.TimelineWorld.facts
import io.tripventory.shared.domain.timeline.TimelineWorld.film
import io.tripventory.shared.domain.timeline.TimelineWorld.home
import io.tripventory.shared.domain.timeline.TimelineWorld.routine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TimelineFilmPlanTest {
    /** Three countries, a return, a ferry, an island and a day on the move. */
    private suspend fun journeys(edits: TimelineEdits = TimelineEdits()) = facts(edits) {
        routine()
        move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 1600, 45.0, 15.0); move(at(3, 11, 16), 120, "FLYING", 45.3 to 15.3, home)
        move(at(5, 10, 8), 90, "FLYING", home, 45.3 to 25.3); visit(at(5, 10, 12), 1400, 45.0, 25.0)
        move(at(5, 11, 12), 40, "CYCLING", 45.0 to 25.0, 45.08 to 25.05); trail(at(5, 11, 12), 40, 45.0 to 25.0, 45.08 to 25.05)
        move(at(5, 11, 13), 180, "IN_TRAIN", 45.1 to 25.05, 45.0 to 29.0); move(at(5, 11, 17), 300, "IN_FERRY", 45.0 to 29.9, 45.0 to 32.1)
        visit(at(5, 12, 9), 1400, 45.0, 35.0); visit(at(5, 13, 20), 3000, 40.0, 38.0); move(at(5, 16, 8), 240, "FLYING", 40.0 to 38.0, home)
        move(at(9, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(9, 10, 12), 2600, 45.0, 15.0); move(at(9, 13, 8), 120, "FLYING", 45.3 to 15.3, home); back()
    }
    private fun TimelineFacts.with(edits: TimelineEdits) = TimelineFacts(history, TimelineWorld, edits)
    private fun TimelinePlan.names() = titles.flatMap { it.lands + listOfNotNull(it.town) } + labels.map { it.town }
    private fun TimelinePlan.near(lat: Double, lon: Double, km: Double) = spans.any { s -> (if (s.plane) listOf(s.points.first(), s.points.last()) else s.points).any { (it.unit() - TimelineVector.of(lat, lon)).length * 6_371 < km } }
    private fun TimelinePlan.held(trip: Int) = spans.filter { it.trip == trip }.let { it.last().end - it.first().start } / TimelineLength.FPS
    private fun check(plan: TimelinePlan) {
        assertTrue(plan.frames <= plan.length.frames, "${plan.frames}")
        assertEquals(0.0, plan.spans.first().start); assertEquals(plan.run.toDouble(), plan.spans.last().end, 1e-6)
        plan.spans.zipWithNext { a, b -> assertEquals(a.end, b.start, 1e-9); assertTrue((a.points.last().unit() - b.points.first().unit()).length < .02, "The pen never leaves the globe") }
        var km = 0.0; var at = plan.look(0.0)
        for (f in 0 until plan.run) {
            plan.kilometres(f.toDouble()).let { assertTrue(it >= km - 1e-6); km = it }
            val look = plan.look(f.toDouble()); val height = plan.height(f.toDouble())
            // The eye glides: between two pictures it never moves by more than a part of what it sees.
            assertTrue((look - at).length < .5 * height, "$f"); at = look
            assertTrue(height in .01..4.0, "$f: $height")
        }
        assertEquals(plan.km, plan.kilometres(plan.run.toDouble()), 1.0)
        for (t in plan.titles) assertTrue(t.from in 0..<t.to && t.to <= plan.run, "$t")
        assertEquals(plan.chapters, plan.chapters.sorted())
    }

    @Test fun oneLineIsExactInBothLengths() = runTest {
        val facts = journeys()
        val minute = assertNotNull(film(facts)); val long = assertNotNull(film(facts, TimelineLength.LONG))
        check(minute); check(long)
        assertTrue(long.run >= minute.run); assertEquals(minute.km, long.km)
        assertEquals(2026, minute.year); assertEquals(3, minute.journey.trips.size)
        assertTrue(listOf("BBB", "CCC", "DDD").all { it in minute.names() })
        assertEquals(minute.revision, assertNotNull(film(journeys())).revision)
        assertNotEquals(minute.revision, assertNotNull(film(facts.with(TimelineEdits(countriesOnly = true)))).revision)
        assertFalse(minute.moon); assertTrue(minute.laps in .1..1.0)
    }

    /** Nobody can follow a vehicle that changes in a blink, so the light goes alone then, and the eye never darts about. */
    @Test fun ridesAreLongEnoughAndTheEyeIsCalm() = runTest {
        for (length in TimelineLength.entries) {
            val plan = assertNotNull(film(journeys(), length))
            assertEquals(0, plan.carriers.first().from); assertEquals(plan.run, plan.carriers.last().to)
            assertTrue(plan.carriers.zipWithNext().all { (a, b) -> a.to == b.from })
            for (c in plan.carriers) if (c.mode != null && c.mode != TimelineMode.FLIGHT) assertTrue(c.to - c.from >= 18, "$c")
            fun step(f: Int) = (plan.look(f + 1.0) - plan.look(f.toDouble())).length / plan.height(f.toDouble())
            for (f in 1 until plan.run - 2) { assertTrue(step(f) < .06, "$f ${step(f)}"); assertTrue(abs(step(f) - step(f - 1)) < .012, "$f") }
            for (s in plan.spans) { assertEquals(0.0, s.eased(0.0)); assertEquals(1.0, s.eased(1.0), 1e-9) }
        }
    }

    /** A day of driving around a far place fills the picture. From as high as the flight it would be a car twitching on a dot. */
    @Test fun theEyeGoesDownToTheRoadsOfAFarPlace() {
        fun way(mode: TimelineMode, hour: Int, km: Double, vararg p: Pair<Double, Double>) = TimelineWay(mode, DoubleArray(p.size) { p[it].first }, DoubleArray(p.size) { p[it].second }, LongArray(p.size) { at(3, 10, hour) + it * 600 }, km)
        val near = 45.0 to 5.0; val far = 45.0 to 35.0; val end = 45.2 to 35.2
        val loops = Array(13) { if (it % 2 == 0) far else end }
        val trip = TimelineTrip("far", TimelineMoment(at(3, 10, 6)), TimelineMoment(at(3, 10, 22)),
            listOf(way(TimelineMode.FLIGHT, 6, 2_350.0, near, far), way(TimelineMode.CAR, 10, 325.0, *loops), way(TimelineMode.FLIGHT, 18, 2_350.0, far, near)), 2_350.0, false, emptyList(), null, emptyList())
        for (length in TimelineLength.entries) {
            val plan = assertNotNull(TimelinePlanner.plan(TimelineJourney(2026, listOf(trip), listOf(trip), false), length))
            val drive = plan.spans.single { it.mode == TimelineMode.CAR }
            val frames = drive.start.toInt()..drive.end.toInt()
            // The road is about 27 km long: from .05 radii of the earth the picture is about 200 km wide.
            assertTrue(frames.minOf { plan.height(it.toDouble()) } < .05); assertTrue(frames.count() > 40)
            assertTrue((1 until plan.run).maxOf { plan.height(it.toDouble()) } > .3)
            // The same road is driven there and back once, and the kilometres stay those of the whole day.
            assertTrue(drive.length * 6_371 < 70); assertEquals(5_025.0, plan.km, 1.0)
            for (f in 1 until plan.run) assertTrue(abs(kotlin.math.ln(plan.height(f.toDouble()) / plan.height(f - 1.0))) < .26)
        }
    }

    @Test fun redactedRoadRetainsOriginalCornerAndRejectsBridgingHiddenZone() {
        val points = doubleArrayOf(0.0, 0.0, 1.0)
        val longitudes = doubleArrayOf(0.0, 1.0, 1.0)
        val times = longArrayOf(at(3, 10, 8), at(3, 10, 10), at(3, 10, 12))
        val way = TimelineWay(TimelineMode.CAR, points, longitudes, times, 222.0)
        // Gaussian resampling of the unredacted corner crosses this center,
        // even though each recorded segment stays outside the screened circle.
        val zone = TimelineZone(0.0080622498, 0.9848458866, 100.0)
        assertTrue(TimelineRoutePrivacy.permits(way, listOf(zone), emptySet(), TimelineWorld))
        val bridge = TimelineWay(TimelineMode.CAR, doubleArrayOf(0.0, 1.0),
            doubleArrayOf(1.0, 1.0), longArrayOf(times[0], times[2]), 111.0)
        assertFalse(TimelineRoutePrivacy.permits(bridge, listOf(TimelineZone(0.5, 1.0, 100.0)), emptySet(), TimelineWorld))
        val trip = TimelineTrip("corner", TimelineMoment(times.first()), TimelineMoment(times.last()), listOf(way),
            222.0, false, emptyList(), null, emptyList())
        val plan = assertNotNull(TimelinePlanner.plan(TimelineJourney(2026, listOf(trip), listOf(trip),
            preserveRouteGeometry = true), TimelineLength.MINUTE))
        assertEquals(points.indices.map { TimelineVector.of(points[it], longitudes[it]) }, plan.spans.single().points)
        assertTrue(plan.journey.preserveRouteGeometry)
    }

    @Test fun aPrivateWorkCircleCannotBeCrossedByThePublicExampleArc() {
        val time = at(2, 20, 7)
        val route = TimelineWay(TimelineMode.FLIGHT, doubleArrayOf(51.77, 47.26),
            doubleArrayOf(19.47, 11.35), longArrayOf(time, time + 105 * 60), 900.0)
        val originalWork = TimelineZone(51.748, 19.405, 800.0, TimelinePrivacy.WORK)
        val ordinaryWork = TimelineZone(51.83, 19.46, 800.0, TimelinePrivacy.WORK)
        assertFalse(TimelineRoutePrivacy.permits(route, listOf(originalWork), emptySet(), TimelineWorld))
        assertTrue(TimelineRoutePrivacy.permits(route, listOf(ordinaryWork), emptySet(), TimelineWorld))
    }

    @Test fun anOmittedWorkPointRejectsOnlyItsJourneyAndNeverBridgesTheGap() = runTest {
        suspend fun example(privatePoint: Boolean) = facts {
            routine()
            move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3)
            visit(at(3, 10, 12), 1400, 45.0, 15.0)
            if (privatePoint) position(at(3, 11, 8), TimelineWorld.work.first, TimelineWorld.work.second)
            move(at(3, 11, 16), 120, "FLYING", 45.3 to 15.3, home)
            move(at(5, 10, 8), 90, "FLYING", home, 45.3 to 25.3)
            visit(at(5, 10, 12), 1400, 45.0, 25.0)
            move(at(5, 11, 16), 120, "FLYING", 45.3 to 25.3, home)
            back()
        }
        val safe = assertNotNull(film(example(false)))
        val screened = assertNotNull(film(example(true)))
        assertTrue("BBB" in safe.names() && "CCC" in safe.names())
        assertFalse("BBB" in screened.names())
        assertTrue("CCC" in screened.names())
        assertTrue(screened.km < safe.km)
    }

    @Test fun routeShapeFailsClosedEvenWithoutGeographicExclusions() {
        val time = at(3, 10, 8)
        fun way(lons: DoubleArray, epochs: LongArray = longArrayOf(time, time + 60),
                mode: TimelineMode = TimelineMode.CAR) =
            TimelineWay(mode, DoubleArray(lons.size), lons, epochs, 100.0)
        fun permitted(way: TimelineWay, zones: List<TimelineZone> = emptyList()) =
            TimelineRoutePrivacy.permits(way, zones, emptySet(), TimelineWorld)
        fun planning(way: TimelineWay): TimelinePlan? {
            val trip = TimelineTrip("shape", TimelineMoment(time), TimelineMoment(time + 60), listOf(way),
                100.0, false, emptyList(), null, emptyList())
            // This corresponds to a film with a non-geographic hidden filter:
            // no zones and no hidden countries, but no smoothing is permitted.
            return TimelinePlanner.plan(TimelineJourney(2026, listOf(trip), listOf(trip),
                preserveRouteGeometry = true), TimelineLength.MINUTE)
        }
        val ambiguous = way(doubleArrayOf(0.0, 180.0))
        val nearlyAntipodal = way(doubleArrayOf(0.0, 179.9999999))
        for (invalid in listOf(ambiguous, nearlyAntipodal,
                way(doubleArrayOf(0.0, 1.0), longArrayOf(time)),
                way(doubleArrayOf(0.0, 1.0), longArrayOf(time + 60, time)),
                // The flight renderer would skip the intermediate point.
                way(doubleArrayOf(0.0, 90.0, 180.0), longArrayOf(time, time + 30, time + 60),
                    TimelineMode.FLIGHT))) {
            assertFalse(permitted(invalid))
            assertNull(planning(invalid))
        }
        val dateline = way(doubleArrayOf(179.0, -179.0))
        assertTrue(permitted(dateline))
        assertFalse(permitted(dateline, listOf(TimelineZone(0.0, 180.0, 100.0))))
        val coincident = way(doubleArrayOf(2.0, 2.0), longArrayOf(time, time))
        assertTrue(permitted(coincident, listOf(TimelineZone(0.0, 1.0, 100.0))))
        assertFalse(permitted(coincident, listOf(TimelineZone(0.0, 2.0, 100.0))))
        assertTrue(permitted(way(doubleArrayOf(0.0, 1.0), longArrayOf(time, time))))
    }

    @Test fun admittedNearAntipodalAndCoincidentFlightArcsStayOnTheCertifiedSphere() {
        val time = at(3, 10, 8)
        fun flight(toLon: Double, km: Double): List<TimelineVector> {
            val way = TimelineWay(TimelineMode.FLIGHT, doubleArrayOf(0.0, 0.0), doubleArrayOf(0.0, toLon),
                longArrayOf(time, time + 60), km)
            assertTrue(TimelineRoutePrivacy.permits(way, emptyList(), emptySet(), TimelineWorld))
            val trip = TimelineTrip("arc", TimelineMoment(time), TimelineMoment(time + 60), listOf(way),
                km, false, emptyList(), null, emptyList())
            val plan = assertNotNull(TimelinePlanner.plan(TimelineJourney(2026, listOf(trip), listOf(trip),
                preserveRouteGeometry = true), TimelineLength.MINUTE))
            val points = plan.spans.single().points
            assertEquals(TimelineVector.of(0.0, 0.0), points.first())
            assertEquals(TimelineVector.of(0.0, toLon), points.last())
            assertTrue(points.all { p -> p.x.isFinite() && p.y.isFinite() && p.z.isFinite() &&
                p.length in 0.999999999..1.160000001 && abs(p.z) < 1e-10 })
            return points
        }
        // Only 1.01e-8 radians short of PI: within the permitted minor-arc
        // range, but on IEEE doubles acos(dot) may round the angle to PI.
        val lon = 180.0 - (1.01e-8 * 180.0 / kotlin.math.PI)
        val points = flight(lon, 20_000.0)
        assertTrue(points[points.size / 2].y > 1.0) // the eastward half-circle, not the opposite side
        flight(0.0, 0.0)
        flight(1e-12, 0.0)
    }

    @Test fun everyChangeOfTransportIsSeen() = runTest {
        val plan = assertNotNull(film(journeys(), TimelineLength.LONG))
        assertTrue(plan.carriers.map { it.mode }.containsAll(listOf(TimelineMode.FLIGHT, TimelineMode.TRAIN, TimelineMode.FERRY)), "${plan.carriers}")
        for (length in TimelineLength.entries) { val film = assertNotNull(film(journeys(), length)); for (s in film.spans.filter { it.plane }) for (f in s.start.toInt() + 1..s.end.toInt() - 1) assertEquals(TimelineMode.FLIGHT, film.carrier(f.toDouble()).mode, "$f") }
        // A flight leaves the ground and comes back to it, and everything else stays there.
        for (s in plan.spans) if (s.plane) assertTrue(s.points.maxOf { it.length } > 1.005) else assertTrue(s.points.all { it.length < 1.005 })
    }

    @Test fun whatIsFarGetsTimeAndWhatIsUsualFlashesByWithoutAName() = runTest {
        val facts = facts {
            routine()
            for (i in 0..5) { move(at(3, 2 + i * 4, 8), 90, "IN_PASSENGER_VEHICLE", home, 45.9 to 5.9); visit(at(3, 2 + i * 4, 10), 300, 45.9, 5.9); move(at(3, 2 + i * 4, 16), 90, "IN_PASSENGER_VEHICLE", 45.9 to 5.9, home); visit(at(3, 2 + i * 4, 19), 700, home.first, home.second, "INFERRED_HOME") }
            move(at(5, 10, 8), 400, "FLYING", home, 45.3 to 45.3); visit(at(5, 10, 18), 3_000, 45.0, 45.0); move(at(5, 13, 8), 400, "FLYING", 45.3 to 45.3, home); back()
        }
        val plan = assertNotNull(film(facts)); check(plan)
        val (often, rare) = plan.journey.trips.indices.partition { plan.journey.trips[it].often }
        assertEquals(6, often.size); assertEquals(1, rare.size)
        assertTrue(often.all { plan.held(it) <= .4 } && plan.held(rare.single()) >= 2.5, "${plan.journey.trips.indices.map { plan.held(it) }}")
        for (i in often) assertTrue(plan.titles.none { it.from >= plan.spans.first { s -> s.trip == i }.start && it.to <= plan.spans.last { s -> s.trip == i }.end })
        // The eye goes down to the far place.
        assertTrue(plan.spans.filter { it.trip == rare.single() }.minOf { plan.height(it.end - 1) } < 1.0)
    }

    @Test fun hidingTakesEveryTraceAndBringingBackRestoresTheSameFilm() = runTest {
        val facts = journeys(); val plan = assertNotNull(film(facts))
        fun gone(edits: TimelineEdits, lat: Double, lon: Double, vararg names: String) {
            val without = assertNotNull(film(facts.with(edits))); check(without)
            assertTrue(plan.near(lat, lon, 50.0)); assertFalse(without.near(lat, lon, 300.0)); assertTrue(without.names().none { it in names }); assertTrue(without.km < plan.km)
        }
        // A gap in a line points at what was taken out of it, so the whole journey goes.
        gone(TimelineEdits(hiddenCountries = setOf("DDD")), 45.0, 25.0, "CCC", "DDD", "g3", "g4")
        gone(TimelineEdits(hiddenZones = listOf(TimelineZone(45.0, 15.0, 30_000.0))), 45.0, 15.0, "BBB", "g2")
        gone(TimelineEdits(hiddenMonths = setOf(2026 * 12 + 4)), 45.0, 25.0, "CCC", "DDD")
        gone(TimelineEdits(hiddenTrips = setOf(plan.journey.trips[1].id)), 45.0, 25.0, "CCC", "DDD")
        // Hiding is about the film. The list and the import still know.
        val hidden = facts.with(TimelineEdits(hiddenCountries = setOf("DDD")))
        assertTrue(TimelineImport.visits(facts.history, TimelineWorld, hidden.edits, null, null).any { it.country == "DDD" })
        assertEquals(facts.allCountries.map { it.key }, hidden.allCountries.map { it.key })
        val rejected = facts.with(TimelineEdits(answers = mapOf("country:DDD" to false)))
        assertFalse(TimelineImport.visits(facts.history, TimelineWorld, rejected.edits, null, null).any { it.country == "DDD" })
        assertEquals(3, TimelineJourneys.find(facts.with(TimelineEdits(hiddenTrips = setOf(plan.journey.trips[1].id))), TimelineWorld).all.size, "A hidden journey can be brought back")
        assertEquals(plan.revision, film(facts.with(TimelineEdits()))?.revision)
    }

    @Test fun aJourneyWithAnUncertifiedInferredWorkBoundaryCannotBeDrawn() = runTest {
        val work = TimelineWorld.work
        val facts = facts {
            routine()
            visit(at(3, 10, 6), 120, work.first, work.second, "INFERRED_WORK")
            move(at(3, 10, 8), 90, "FLYING", work, 45.3 to 15.3)
            visit(at(3, 10, 12), 1000, 45.0, 15.0)
            move(at(3, 11, 8), 90, "FLYING", 45.3 to 15.3, work)
            back()
        }
        assertTrue(facts.history.zones.any { it.privacy == TimelinePrivacy.WORK })
        val journey = TimelineJourneys.find(facts, TimelineWorld)
        assertTrue(journey.trips.isEmpty() && journey.preserveRouteGeometry)
        val hidden = TimelineJourneys.find(facts.with(TimelineEdits(hiddenZones = listOf(TimelineZone(45.0, 15.0, 2_000.0)))), TimelineWorld)
        assertTrue(hidden.trips.isEmpty() && hidden.preserveRouteGeometry)
    }

    @Test fun aFlightBetweenSafeAirportsStillCannotDrawAcrossAHiddenCountry() {
        val hidden = setOf("BBB")
        val time = at(3, 10, 8)
        val flight = TimelineWay(TimelineMode.FLIGHT, doubleArrayOf(45.0, 45.0),
            doubleArrayOf(5.0, 25.0), longArrayOf(time, time + 90 * 60), 1_500.0)
        // Endpoint clearance is genuine, but says nothing about the visible arc.
        assertTrue(TimelineWorld.certifiesCountryAvoidance(45.0, 5.0, 45.0, 5.0, hidden))
        assertTrue(TimelineWorld.certifiesCountryAvoidance(45.0, 25.0, 45.0, 25.0, hidden))
        assertFalse(TimelineRoutePrivacy.permits(flight, emptyList(), hidden, TimelineWorld))
        assertTrue(TimelineRoutePrivacy.permits(flight, emptyList(), emptySet(), TimelineWorld))
    }

    @Test fun hoursOfFalsePositionsFarAwayAreNoJourney() = runTest {
        suspend fun of(vararg wrong: Triple<Long, Double, Double>) = facts {
            routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 10), 600, 45.0, 15.0)
            if (wrong.isNotEmpty()) path(wrong.toList())
            visit(at(3, 11, 6), 600, 45.0, 15.0); move(at(3, 11, 17), 120, "FLYING", 45.3 to 15.3, home); back()
        }
        val right = assertNotNull(film(of()))
        // Another continent within minutes, where the phone then seems to drive about for hours.
        val wrong = assertNotNull(film(of(*Array(9) { Triple(at(3, 10, 20, 10) + it * 1_800, -40.0 + it * .05, 95.0 + it * .05) })))
        assertEquals(right.km, wrong.km, 1.0); assertEquals(right.journey.trips.map { it.ways.size }, wrong.journey.trips.map { it.ways.size })
    }

    @Test fun countriesOnlyNamesNoTown() = runTest {
        val plan = assertNotNull(film(journeys().with(TimelineEdits(countriesOnly = true))))
        assertTrue(plan.labels.isEmpty()); assertTrue(plan.titles.all { it.town == null })
    }

    @Test fun aFilmHasExactlyOneYear() = runTest {
        val year = TimelineWorld.history(TimelineSynthetic().apply {
            routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 1600, 45.0, 15.0); move(at(3, 11, 16), 120, "FLYING", 45.3 to 15.3, home); back()
            // Left in December and came back in January: it belongs to the year with its middle, and is whole there.
            move(at(12, 30, 8), 90, "FLYING", home, 45.3 to 25.3); visit(at(12, 30, 12), 9 * 1440, 45.0, 25.0)
            val next = TimelineSynthetic.at(2027, 1, 9, 8); move(next, 90, "FLYING", 45.3 to 25.3, home)
            for (d in 0..3) visit(next + 7200 + d * TimelineMoment.DAY, 900, home.first, home.second, "INFERRED_HOME")
        })
        assertEquals(listOf(2026, 2027), TimelineJourneys.years(year)); assertEquals(2026, TimelineJourneys.latest(year), "Two weeks of a new year are no film yet")
        fun of(y: Int) = film(TimelineFacts(year, TimelineWorld, TimelineEdits().ofYear(y)))
        assertEquals(listOf("BBB"), assertNotNull(of(2026)).titles.flatMap { it.lands }.distinct())
        assertEquals(listOf("CCC"), assertNotNull(of(2027)).titles.flatMap { it.lands }.distinct())
        assertNull(of(2025))
        // What is hidden on the other side of New Year is hidden on this one too.
        assertNull(film(TimelineFacts(year, TimelineWorld, TimelineEdits(hiddenStays = setOf(year.stays.first { it.country == "CCC" }.id)).ofYear(2027))))
        assertNull(film(TimelineFacts(year, TimelineWorld, TimelineEdits(hiddenMonths = setOf(2026 * 12 + 11)).ofYear(2027))))
    }

    @Test fun theLargerTownStandsForItsSurroundings() {
        val towns = TimelineTowns.parse("# note\ng7\t10.00\t10.00\t900000\nLittle\t10.05\t10.05\t900\nAlone\t20.00\t20.00\t600\n")
        assertEquals("g7", towns.near(10.04, 10.04)?.id); assertEquals("Alone", towns.near(20.1, 20.1)?.id); assertNull(towns.near(0.0, 0.0))
    }

    @Test fun anAircraftFollowsTheLengthOfTheFlight() {
        assertEquals(listOf("dhc6", "atr72", "b737", "a320", "a330", "b787", "a350"), listOf(90.0, 300.0, 900.0, 2_000.0, 5_000.0, 8_000.0, 12_000.0).map { TimelineCraft.of(TimelineMode.FLIGHT, it) })
    }

    @Test fun anEmptyHistoryMakesNoFilm() = runTest {
        assertNull(film(TimelineFacts(TimelineWorld.history(TimelineSynthetic()), TimelineWorld, TimelineEdits())))
    }

    @Test fun onlyPlacesAndDaysLeaveTheDevice() = runTest {
        val facts = journeys()
        val visits = TimelineImport.visits(facts.history, TimelineWorld, TimelineEdits(), null, null)
        assertEquals(visits, TimelineImport.visits(facts.history, TimelineWorld, TimelineEdits(from = 2026 * 12 + 8, hiddenCountries = setOf("BBB"), length = TimelineLength.LONG), null, null))
        assertEquals(2, visits.count { it.place?.id == "g2" }, "Two journeys to one place are two visits")
        assertEquals(visits.size, visits.distinctBy { it.id }.size)
        assertTrue(visits.none { it.country == "AAA" }, "Home is no journey")
        val text = TimelineImport.exchange(visits, { "Place $it" }, { "Country $it" }, { "Trip" }, true)
        for (secret in listOf("synthetic", "45.0", "latLng", "INFERRED", "FLYING", "flight", "rating", "T12")) assertFalse(secret in text, secret)
        val root = Json.parseToJsonElement(text).jsonObject
        assertEquals("1.1", root.getValue("schemaVersion").jsonPrimitive.content)
        assertEquals(visits.size, root.getValue("journeys").jsonArray.sumOf { it.jsonObject.getValue("visits").jsonArray.size })
        assertTrue(TimelineImport.possibleFlights(facts.history, null, null) >= 5)
    }
}
