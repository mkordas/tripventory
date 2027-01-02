package io.tripventory.shared.domain.timeline

import io.tripventory.shared.domain.timeline.TimelineWorld.at
import io.tripventory.shared.domain.timeline.TimelineWorld.back
import io.tripventory.shared.domain.timeline.TimelineWorld.facts
import io.tripventory.shared.domain.timeline.TimelineWorld.film
import io.tripventory.shared.domain.timeline.TimelineWorld.history
import io.tripventory.shared.domain.timeline.TimelineWorld.home
import io.tripventory.shared.domain.timeline.TimelineWorld.routine
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The control cases: each must give no country and no place that the traveller did not really visit. */
class TimelineAnalysisTest {
    // Recognition tests measure local evidence, not the public film privacy window.
    private fun TimelineFacts.strong() = allCountries.filter { !it.home && it.evidence == TimelineEvidence.STRONG }.map { it.key }
    private fun TimelineFacts.strongPlaces() = claims.filter { it.evidence == TimelineEvidence.STRONG }.map { it.id }.toSet()

    @Test fun aChangeOfPlanesIsNotAVisitAndACityBreakOfThreeHoursIs() = runTest {
        val airport = 45.3 to 15.3
        fun TimelineSynthetic.trip(stop: TimelineSynthetic.() -> Unit) { routine(); move(at(3, 10, 8), 90, "FLYING", home, airport); stop(); move(at(3, 10, 15), 120, "FLYING", airport, 45.3 to 25.3); visit(at(3, 10, 18), 2000, 45.0, 25.0) }
        val transit = facts { trip { visit(at(3, 10, 9, 40), 300, airport.first, airport.second) } }
        assertEquals(listOf("CCC"), transit.strong())
        assertTrue(transit.history.stays.any { TimelineReason.AIRPORT_TRANSIT in it.reasons || TimelineReason.AIRPORT_ONLY in it.reasons })
        val city = facts { trip { visit(at(3, 10, 10, 30), 170, 45.0, 15.0) } }
        assertEquals(listOf("BBB", "CCC"), city.strong())
    }

    @Test fun flyingOverASingleJumpAndANightFerryAddNothing() = runTest {
        val over = facts { routine(); move(at(3, 10, 8), 240, "FLYING", home, 45.3 to 35.3); path((0..23).map { Triple(at(3, 10, 8) + it * 600L, 45.1, 5.1 + it * 1.3) }); visit(at(3, 10, 13), 2000, 45.0, 35.0) }
        assertEquals(listOf("DDD"), over.strong())
        val jump = facts { routine(); visit(at(3, 10, 8), 300, home.first, home.second); position(at(3, 10, 13, 5), 45.0, 25.0); position(at(3, 10, 13, 6), 45.0, 25.0); visit(at(3, 10, 13, 10), 300, home.first, home.second) }
        assertEquals(emptyList(), jump.strong())
        val night = facts { routine(); move(at(3, 10, 20), 720, "IN_FERRY", 45.0 to 29.9, 45.0 to 32.1); path((0..72).map { Triple(at(3, 10, 20) + it * 600L, 45.0, 30.9 + it * .0005) }); visit(at(3, 11, 9), 2000, 45.0, 35.0) }
        assertEquals(listOf("DDD"), night.strong())
        assertTrue(night.history.stays.none { it.evidence == TimelineEvidence.STRONG && it.shore == null })
    }

    @Test fun beingNearAnEntryOfTheListIsOnlyAQuestion() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 47.0 to 16.0); visit(at(3, 10, 12), 2000, 47.0, 16.0); visit(at(3, 12, 10), 180, 47.302, 16.300); visit(at(3, 13, 10), 180, 47.6, 16.6); back() }
        val claim = assertNotNull(facts.claims.firstOrNull { it.id == "u1" }, "Two points of one serial entry are one entry")
        assertEquals(1, facts.claims.count { it.id == "u1" })
        assertEquals(TimelineEvidence.REVIEW, claim.evidence); assertFalse("u1" in facts.strongPlaces())
        // The country of the same stay does not wait for the answer.
        assertEquals(listOf("BBB"), facts.strong())
        val question = TimelineQuestions.next(facts).first { "u1" in it.ids }
        val yes = TimelineFacts(facts.history, TimelineWorld, TimelineQuestions.answer(facts.edits, question, "u1"))
        assertTrue("u1" in yes.strongPlaces())
        assertEquals(1, yes.count(TimelinePlaceKind.UNESCO))
        val no = TimelineFacts(facts.history, TimelineWorld, TimelineQuestions.answer(facts.edits, question, null))
        assertEquals(0, no.count(TimelinePlaceKind.UNESCO)); assertEquals(listOf("BBB"), no.strong())
        assertTrue(TimelineQuestions.next(no).none { "u1" in it.ids })
    }

    @Test fun neighboursAreAskedAboutTogetherAndNeverBothCounted() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 25.3); visit(at(3, 10, 12), 1000, 45.0, 25.0); visit(at(3, 11, 12), 120, 46.001, 26.0); back() }
        val question = TimelineQuestions.next(facts).first { it.kind == TimelineQuestionKind.PLACE }
        assertEquals(setOf("u2", "u3"), question.ids.toSet())
        val after = TimelineFacts(facts.history, TimelineWorld, TimelineQuestions.answer(facts.edits, question, "u3"))
        assertEquals(setOf("u3"), after.strongPlaces().filter { it[0] == 'u' }.toSet())
        assertEquals(1, after.count(TimelinePlaceKind.UNESCO))
    }

    @Test fun aBorderIsNotCrossedByAnOutline() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.0 to 15.0); visit(at(3, 10, 12), 1000, 45.0, 15.0); visit(at(3, 12, 12), 240, 45.0, 20.01) }
        assertEquals(listOf("BBB"), facts.strong())
    }

    @Test fun placesInsidePlacesAndOneTripTwiceAreOne() = runTest {
        fun TimelineSynthetic.trip() { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 1000, 45.0, 15.0); visit(at(3, 10, 13), 60, 45.001, 15.001, level = 1); visit(at(3, 10, 14), 60, 45.002, 15.0, level = 1) }
        val one = history(TimelineSynthetic().apply { trip() })
        assertEquals(1, one.stays.count { it.country == "BBB" && it.evidence == TimelineEvidence.STRONG })
        assertEquals(2, one.stays.first { it.country == "BBB" }.inside.size)
        val twice = history(TimelineSynthetic().apply { trip() }, TimelineSynthetic().apply { trip() })
        assertEquals(one.stays.map { it.id }, twice.stays.map { it.id }); assertEquals(one.legs.size, twice.legs.size)
        assertTrue(twice.stays.all { it.sources == setOf(0, 1) })
    }

    @Test fun theOrderOfTheFilesChangesNothing() = runTest {
        fun a() = TimelineSynthetic().apply {
            routine()
            // A recorded home departure after the private work routine is
            // essential; otherwise a conservative route correctly refuses
            // to bridge from the old home observation past an omitted point.
            visit(at(3, 10, 7), 60, home.first, home.second, "INFERRED_HOME")
            visit(at(3, 10, 12), 1000, 45.0, 15.0)
            trail(at(3, 11, 12), 60, 45.0 to 15.0, 45.1 to 15.1)
            visit(at(3, 11, 20), 600, home.first, home.second, "INFERRED_HOME")
        }
        fun b() = TimelineSynthetic(0).apply { visit(at(3, 10, 13), 900, 45.001, 15.0); visit(at(3, 20, 12), 1000, 45.0, 25.0); trail(at(3, 11, 12), 60, 45.0 to 15.0, 45.1 to 15.1) }
        val ab = history(a(), b()); val ba = history(b(), a())
        fun seen(h: TimelineHistory) = h.stays.map { listOf(it.id, it.start.epoch, it.end.epoch, it.country, it.evidence, it.reasons) }
        assertEquals(seen(ab), seen(ba)); assertEquals(ab.samples.size, ba.samples.size)
        assertEquals(assertNotNull(film(TimelineFacts(ab, TimelineWorld, TimelineEdits()))).revision, film(TimelineFacts(ba, TimelineWorld, TimelineEdits()))?.revision)
    }

    @Test fun staysAreFoundInPositionsAloneWhereverGoogleListedNothing() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); for (i in 0..40) position(at(3, 10, 12) + i * 600L, 45.0 + i % 3 * .0004, 15.0) ; for (i in 0..2) position(at(3, 20, 12) + i * 60L, 45.0, 25.0) }
        assertEquals(listOf("BBB"), facts.strong())
        assertTrue(facts.history.recovered.any { it.country == "BBB" && it.origin == TimelineOrigin.TRACE })
    }

    @Test fun aSilentMonthIsNotSpentAtHome() = runTest {
        val h = history(TimelineSynthetic().apply { routine(4); visit(at(6, 10, 12), 1000, 45.0, 15.0) })
        assertEquals(TimelineCoverage.NONE, h.coverage.first { it.month == 2026 * 12 + 3 }.coverage)
        assertNotEquals(TimelineCoverage.NONE, h.coverage.first { it.month == 2026 * 12 }.coverage)
    }

    @Test fun someoneWhoNeverLeftGetsNoFilmAndNoHome() = runTest {
        val facts = facts { routine(40) }
        assertNull(film(facts)); assertTrue(TimelineJourneys.find(facts, TimelineWorld).all.isEmpty())
        assertTrue(facts.history.stays.all { it.privacy != null })
    }

    @Test fun theLineBeginsAndEndsInTheTownAndNeverAtTheDoor() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 1000, 45.0, 15.0); move(at(3, 11, 12), 90, "FLYING", 45.3 to 15.3, home); trail(at(3, 12, 10), 60, home, 45.05 to 5.05); move(at(3, 12, 10), 60, "WALKING", home, 45.05 to 5.05); back() }
        for (length in TimelineLength.entries) {
            val plan = assertNotNull(film(facts, length))
            val town = TimelineVector.of(45.0, 5.0); val door = TimelineVector.of(home.first, home.second); val work = TimelineVector.of(TimelineWorld.work.first, TimelineWorld.work.second)
            assertTrue((plan.spans.first().points.first().unit() - town).length < 1e-9); assertTrue((plan.spans.last().points.last().unit() - town).length < 1e-9)
            for (f in 0 until plan.run * 4) for (secret in listOf(door, work)) assertTrue((plan.tip(f / 4.0).unit() - secret).length * 6_371 > 1.5, "$f")
        }
    }

    @Test fun whereSomeoneMayBeNowStaysOutOfTheFilm() = runTest {
        val facts = facts { routine(); move(at(3, 10, 8), 90, "FLYING", home, 45.3 to 15.3); visit(at(3, 10, 12), 1000, 45.0, 15.0) }
        assertEquals(listOf("BBB"), facts.strong()) // remains visible in private review
        assertFalse("BBB" in facts.countryKeys)
        assertNull(film(facts))
        assertTrue(TimelineImport.visits(facts.history, TimelineWorld, TimelineEdits(), null, null).any { it.country == "BBB" })
    }

    @Test fun latestRawPositionControlsPublicPrivacyWindowAndFigures() = runTest {
        val facts = facts {
            routine()
            visit(at(3, 10), 180, 45.0, 15.0)
            visit(at(3, 14), 180, 45.0, 25.0)
            position(at(3, 14, 21), 45.0, 25.0)
        }
        assertEquals(at(3, 14, 21) - 48 * TimelineMoment.HOUR, facts.history.privacyCutoffEpoch)
        assertTrue("BBB" in facts.countryKeys); assertFalse("CCC" in facts.countryKeys)
        assertTrue(facts.allCountries.any { it.key == "CCC" })
        film(facts)?.let { plan -> for (s in plan.spans) for (p in s.points) assertTrue((p.unit() - TimelineVector.of(45.0, 25.0)).length > .05) }
    }



    @Test fun aRideBelievesItsSpeedAndNotItsLabel() = runTest {
        val h = history(TimelineSynthetic().apply { routine(); move(at(3, 10, 8), 60, "FLYING", 45.0 to 15.0, 45.1 to 15.1); move(at(3, 11, 8), 60, "IN_TRAIN", 45.0 to 15.0, 46.0 to 15.5); move(at(3, 12, 8), 60, "WALKING", 45.0 to 15.0, 47.0 to 16.0) })
        assertEquals(listOf(null, TimelineMode.TRAIN, null), h.legs.filter { it.start.epoch >= at(3, 10, 8) }.map { it.mode })
        assertNull(h.legs.first { it.claimed == TimelineMode.FLIGHT }.mode)
    }
}
