package io.tripventory.shared.domain.timeline

import io.tripventory.shared.domain.timeline.TimelineWorld.at
import io.tripventory.shared.domain.timeline.TimelineWorld.back
import io.tripventory.shared.domain.timeline.TimelineWorld.facts
import io.tripventory.shared.domain.timeline.TimelineWorld.home
import io.tripventory.shared.domain.timeline.TimelineWorld.routine
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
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
    private fun check(plan: TimelinePlan) {
        assertEquals(if (plan.length == TimelineLength.SHORT) 720 else 1800, plan.frames)
        assertEquals(0, plan.shots.first().start); assertEquals(plan.frames, plan.shots.last().end)
        plan.shots.zipWithNext { a, b -> assertEquals(a.end, b.start) }
        for (s in plan.shots.filter { it.role == TimelineShotRole.NAMES || it.role == TimelineShotRole.SCENE }) assertTrue(s.frames >= 45, "$s")
        assertEquals(plan.figures.first { it.kind == TimelineFigureKind.COUNTRIES }.value, plan.counter(plan.frames - 1))
        assertEquals(plan.reveals.size, plan.reveals.distinctBy { it.key }.size)
    }

    @Test fun bothMontagesAreExactAndTheLongOneShowsMore() = runTest {
        val facts = journeys()
        val short = TimelinePlanner.plan(facts); val story = TimelinePlanner.plan(facts.with(TimelineEdits(length = TimelineLength.STORY)))
        check(short); check(story)
        assertTrue(story.scenes.size > short.scenes.size)
        assertEquals(short.figures, story.figures)
        assertEquals(setOf("BBB", "CCC", "DDD"), short.countries.toSet() - "AAA")
        assertEquals(short.revision, TimelinePlanner.plan(journeys()).revision)
    }

    @Test fun anotherVersionPinsRhythmAndUndoAreDecisionsOnTheSamePlan() = runTest {
        val facts = journeys()
        val story = TimelineEdits(length = TimelineLength.STORY)
        val before = TimelinePlanner.plan(facts.with(story))
        for (e in TimelineEmphasis.entries) check(TimelinePlanner.plan(facts.with(story.copy(emphasis = e))))
        val all = TimelineSceneFinder(facts).scenes
        val pin = all.last().id
        val pinned = TimelinePlanner.plan(facts.with(story.copy(pinned = listOf(pin))))
        check(pinned); assertTrue(pinned.scenes.any { it.id == pin })
        assertTrue(TimelinePlanner.plan(facts.with(TimelineEdits(pinned = listOf(pin)))).scenes.any { it.id == pin })
        val many = TimelinePlanner.plan(facts.with(TimelineEdits(pinned = all.map { it.id })))
        check(many); assertEquals(all.size - many.scenes.size, many.overflow.size)
        val dropped = TimelinePlanner.plan(facts.with(story.copy(dropped = setOf(before.scenes.first().id))))
        check(dropped); assertFalse(dropped.scenes.any { it.id == before.scenes.first().id })
        assertEquals(before.revision, TimelinePlanner.plan(facts.with(story)).revision)
        for (bpm in listOf(61.7, 97.3, 128.0, 173.9)) for (shift in listOf(-140, 0, 333)) for (l in TimelineLength.entries) check(TimelinePlanner.plan(facts.with(TimelineEdits(length = l, rhythm = TimelineRhythm(bpm, shift)))))
    }

    @Test fun aCutOnTheBeatIsCountedFromTheStartAndDoesNotDrift() = runTest {
        val facts = journeys(); val bpm = 127.3
        val plan = TimelinePlanner.plan(facts.with(TimelineEdits(length = TimelineLength.STORY, rhythm = TimelineRhythm(bpm))))
        val free = TimelinePlanner.plan(facts.with(TimelineEdits(length = TimelineLength.STORY)))
        assertNotEquals(free.shots.map { it.start }, plan.shots.map { it.start })
        val beat = 60 / bpm * 30
        for (s in plan.shots.drop(1).filter { s -> free.shots.none { it.start == s.start } }) assertTrue(kotlin.math.abs(s.start / beat - kotlin.math.round(s.start / beat)) * beat <= .51, "${s.start}")
    }

    @Test fun hidingTakesEveryTraceAndBringingBackRestoresTheSameFilm() = runTest {
        val facts = journeys(); val plan = TimelinePlanner.plan(facts.with(TimelineEdits(length = TimelineLength.STORY)))
        val hidden = facts.with(TimelineEdits(length = TimelineLength.STORY, hiddenCountries = setOf("DDD")))
        val without = TimelinePlanner.plan(hidden); check(without)
        assertEquals(plan.figures.first().value - 1, without.figures.first().value)
        assertFalse("DDD" in without.toString()); assertFalse("g4" in without.toString()); assertFalse("i1" in without.toString())
        for ((lat, lon) in without.scenes.flatMap { it.points } + without.hooks.flatMap { it.points }) assertNotEquals("DDD", TimelineWorld.country(lat, lon)?.key)
        // Hiding is about the film. The list and the import still know.
        assertTrue(TimelineImport.visits(facts.history, TimelineWorld, hidden.edits, null, null).any { it.country == "DDD" })
        val zone = facts.with(TimelineEdits(length = TimelineLength.STORY, hiddenZones = listOf(TimelineZone(45.0, 15.0, 30_000.0))))
        assertFalse("g2" in TimelinePlanner.plan(zone).toString())
        val rejected = facts.with(TimelineEdits(answers = mapOf("country:DDD" to false)))
        assertFalse(TimelineImport.visits(facts.history, TimelineWorld, rejected.edits, null, null).any { it.country == "DDD" })
        assertEquals(plan.revision, TimelinePlanner.plan(facts.with(TimelineEdits(length = TimelineLength.STORY))).revision)
    }

    @Test fun aReturnIsSeenOnceInTheSumAndTwiceInTheStory() = runTest {
        val facts = journeys()
        assertEquals(1, facts.places.count { it.id == "g2" })
        assertTrue(TimelineSceneFinder(facts).scenes.any { it.kind == TimelineSceneKind.RETURN && "BBB" in it.countries })
        assertTrue(TimelineSceneFinder(facts.with(TimelineEdits(returns = false))).scenes.none { it.kind == TimelineSceneKind.RETURN })
        assertTrue(facts.chapters.size >= 3)
    }

    @Test fun noRecordAndNoHookWithoutProof() = runTest {
        val facts = journeys(); val finder = TimelineSceneFinder(facts)
        for (scene in finder.scenes) { assertTrue(scene.proof.isNotEmpty(), scene.id); for (id in scene.proof) assertTrue(facts.history.stay(id) != null || id in facts.history.legById, "$id of ${scene.id}") }
        // Home lies at the latitude of the line between the two farthest places, so that line is no opening and the map fills in.
        assertEquals(listOf(TimelineHookKind.RETURN, TimelineHookKind.MAP), finder.hooks.map { it.kind })
        val none = facts { routine() }
        assertTrue(TimelineSceneFinder(none).scenes.none { it.kind == TimelineSceneKind.RECORD })
        assertTrue(TimelineSceneFinder(none).hooks.all { it.kind == TimelineHookKind.MAP })
    }

    @Test fun anIconIsOnlyAPicture() = runTest {
        val facts = journeys()
        val leg = facts.history.legs.first { it.mode == TimelineMode.FERRY }
        val bus = facts.with(TimelineEdits(icons = mapOf(leg.id to TimelineMode.BUS)))
        assertEquals(TimelineMode.BUS, bus.icon(leg)); assertNull(facts.with(TimelineEdits(icons = mapOf(leg.id to null))).icon(leg)); assertNull(facts.with(TimelineEdits(transport = false)).icon(leg))
        assertEquals(facts.countries.map { it.key }, bus.countries.map { it.key })
        assertEquals(TimelineImport.possibleFlights(facts.history, null, null), TimelineImport.possibleFlights(bus.history, null, null))
    }

    @Test fun aHiddenMonthLeavesTheFilmAndNotTheList() = runTest {
        val all = journeys()
        val may = all.chapters.first { "CCC" in it.countries }.start.month!!
        val facts = all.with(TimelineEdits(hiddenMonths = setOf(may)))
        val plan = TimelinePlanner.plan(facts)
        check(plan)
        assertEquals(setOf("BBB"), plan.countries.toSet() - "AAA")
        assertTrue(facts.legs.none { it.start.month == may }); assertTrue(plan.scenes.none { it.month == may }); assertTrue(plan.hooks.none { "CCC" in it.countries || "DDD" in it.countries })
        assertEquals(all.allCountries.map { it.key }, facts.allCountries.map { it.key })
        assertNotEquals(TimelinePlanner.plan(all).revision, plan.revision)
        assertEquals(TimelinePlanner.plan(all).revision, TimelinePlanner.plan(all.with(TimelineEdits())).revision)
    }

    @Test fun inTheSweepACountryArrivesWithItsOwnMonth() = runTest {
        // Only the names are pinned down by scenes, so dropping every scene sends the later countries to the sweep.
        val all = journeys()
        val facts = all.with(TimelineEdits(dropped = TimelineSceneFinder(all).scenes.mapTo(hashSetOf()) { it.id }))
        for (length in TimelineLength.entries) {
            val plan = TimelinePlanner.plan(facts.with(facts.edits.copy(length = length)))
            check(plan)
            val sweep = plan.shots.first { it.role == TimelineShotRole.SWEEP }
            for (r in plan.reveals.filter { it.frame >= sweep.start }) {
                val month = TimelineMoment.monthAt(facts.countries.first { it.key == r.key }.first.start.epoch)
                assertTrue(TimelinePlanner.monthAt(sweep, r.frame, plan.firstMonth!!, plan.lastMonth!!) >= month, "$r")
                assertTrue(r.frame < sweep.end)
            }
        }
    }

    @Test fun anEmptyAndAnEndlessHistoryBothMakeAFilm() = runTest {
        val empty = TimelineFacts(TimelineWorld.history(TimelineSynthetic()), TimelineWorld, TimelineEdits())
        assertEquals(0, TimelinePlanner.plan(empty).countries.size)
        assertEquals(TimelineShortage.NOTHING, TimelinePlanner.plan(empty).shortage)
    }

    @Test fun onlyPlacesAndDaysLeaveTheDevice() = runTest {
        val facts = journeys()
        val visits = TimelineImport.visits(facts.history, TimelineWorld, TimelineEdits(), null, null)
        assertEquals(visits, TimelineImport.visits(facts.history, TimelineWorld, TimelineEdits(from = 2026 * 12 + 8, hiddenCountries = setOf("BBB"), length = TimelineLength.STORY), null, null))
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
