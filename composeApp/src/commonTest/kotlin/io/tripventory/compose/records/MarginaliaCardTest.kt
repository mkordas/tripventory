package io.tripventory.compose.records

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.marginalia.DistanceUnit
import io.tripventory.shared.marginalia.EvidenceKind
import io.tripventory.shared.marginalia.MarginEvidence
import io.tripventory.shared.marginalia.MarginFact
import io.tripventory.shared.marginalia.MarginGroup
import io.tripventory.shared.marginalia.MarginValue
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MarginaliaCardTest {
    private val strings = UiStrings(UiLanguages.fromTag("en"))
    private fun fact(id: String, vararg values: Pair<String, MarginValue>) =
        MarginFact(id, MarginGroup.DISTANCE, values.toMap(), listOf(MarginEvidence(EvidenceKind.FLIGHT, "f1")))

    private val laps = fact("EARTH_LAPS", "km" to MarginValue.Distance(48_090.0), "laps" to MarginValue.Number(1.2, 1))
    private val day = fact("BUSIEST_DAY", "n" to MarginValue.Number(4.0), "date" to MarginValue.Date(LocalDate(2024, 5, 3)))
    private val leap = fact("LEAP_DAY", "year" to MarginValue.Text("2024"), "route" to MarginValue.Text("KRK–FRA"))
    private val ticket = fact("LAST_TICKET", "airport" to MarginValue.Text("Tegel"), "days" to MarginValue.Number(3.0))
    private val route = fact("ONE_LETTER_APART", "route" to MarginValue.Text("KRK–KRS"))

    @Test fun theValueLeadsAndIsNeverReadBackFromTheSentence() {
        val notes = marginNotes(listOf(laps, route), mapOf(
            "marginalia.EARTH_LAPS" to "{km}: {laps} laps.",
            "marginalia.ONE_LETTER_APART" to "On {route}, one letter.",
        ), strings)
        assertEquals(listOf("1.2×", "KRK–KRS"), notes.map { it.hero })
        assertEquals("48,090\u00a0km: 1.2 laps.", notes.first().sentence)
    }

    @Test fun aMissingTemplateOrValueHidesTheFact() {
        assertEquals(emptyList(), marginNotes(listOf(laps), emptyMap(), strings))
        assertEquals(emptyList(), marginNotes(listOf(route), mapOf("marginalia.ONE_LETTER_APART" to "{route} {km}"), strings))
    }

    @Test fun milesFollowTheGivenUnit() {
        val short = fact("SHORTER_THAN_MARATHON", "km" to MarginValue.Distance(16.09344))
        assertEquals("10.0\u00a0mi", marginHero(short, emptyMap(), strings, DistanceUnit.MILES))
    }

    @Test fun hidingDatesBlocksEveryFactThatRevealsOne() {
        for (dated in listOf(day, leap, ticket)) assertEquals(ShareBlock.DATES, shareBlock(dated, hideDates = true, numbersOnly = false))
        assertNull(shareBlock(day, hideDates = false, numbersOnly = false))
        assertNull(shareBlock(laps, hideDates = true, numbersOnly = false))
        assertNull(shareBlock(route, hideDates = true, numbersOnly = false))
    }

    @Test fun numbersOnlyBlocksNamesAndAlsoHidesDates() {
        assertEquals(ShareBlock.NAMES, shareBlock(route, hideDates = false, numbersOnly = true))
        assertEquals(ShareBlock.DATES, shareBlock(day, hideDates = false, numbersOnly = true))
        assertNull(shareBlock(laps, hideDates = false, numbersOnly = true))
        val weekday = fact("FAVOURITE_WEEKDAY", "weekday" to MarginValue.Weekday(2), "pct" to MarginValue.Number(50.0))
        assertEquals(ShareBlock.NAMES, shareBlock(weekday, hideDates = false, numbersOnly = true))
        assertNull(shareBlock(weekday, hideDates = true, numbersOnly = false))
    }

    @Test fun staleNotesCannotBeSharedAfterSourceOrOwnDenialAndRegrant() = runTest {
        val cache = OfflineReadCache(MapSettings(), "marginalia-state")
        var live = true
        val note = marginNotes(listOf(laps), mapOf("marginalia.EARTH_LAPS" to "{km}: {laps} laps."), strings).single()
        fun ready() = MarginaliaShelfState(cache, cache.privateReadRevocations.value, { live }, true) {}.also {
            it.ownStamp = cache.privateReadRevocations.value
            it.notes = listOf(note)
            it.sharing = note
        }
        val state = ready()
        assertTrue(state.canUse(note))
        assertTrue(state.canShare(note))
        state.sharing = null
        assertTrue(state.canUse(note))
        assertFalse(state.canShare(note), "A dismissed dialog cannot still export")
        state.sharing = note
        assertFalse(state.canUse(note.copy()), "A captured note must be the current presentation identity")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertFalse(state.canUse(note))
        assertTrue(cache.grantVisitTimeline(cache.beginPrivateRead(key), emptyList()))
        assertFalse(state.canUse(note), "Coalesced source regrant cannot authorize the old note")
        val fresh = ready()
        assertTrue(fresh.canUse(note))
        assertTrue(cache.resolvePrivateRead(MARGINALIA_SCOPE, cache.beginPrivateRead(MARGINALIA_SCOPE), false))
        assertFalse(fresh.canUse(note))
        assertTrue(cache.resolvePrivateRead(MARGINALIA_SCOPE, cache.beginPrivateRead(MARGINALIA_SCOPE), true))
        assertFalse(fresh.canUse(note), "Own authoritative regrant requires a fresh note")
        val restored = ready()
        assertTrue(restored.canUse(note))
        live = false
        assertFalse(restored.canUse(note), "Route/account/history changed before composition")
        live = true
        restored.retire()
        assertFalse(restored.canUse(note))
        assertNull(restored.sharing)
        assertTrue(restored.notes.isEmpty())
    }

    @Test fun evidenceOpensItsOwnRecord() {
        assertEquals(AppRoute.FlightDetail("f1"), marginRoute(MarginEvidence(EvidenceKind.FLIGHT, "f1")))
        assertEquals(AppRoute.EntityCard("a1"), marginRoute(MarginEvidence(EvidenceKind.AIRPORT, "a1")))
        assertEquals(AppRoute.EntityCard("c1"), marginRoute(MarginEvidence(EvidenceKind.COUNTRY, "c1")))
    }
}
