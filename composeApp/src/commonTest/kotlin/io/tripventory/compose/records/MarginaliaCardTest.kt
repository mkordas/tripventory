package io.tripventory.compose.records

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.GoogleLoginGeneration
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.api.MarginaliaSummaryDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.serialization.json.Json
import kotlin.test.assertIs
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

    @Test fun overviewAnchorCountsExactlyTheEmittedMarginaliaItems() {
        val cache = OfflineReadCache(MapSettings(), "marginalia-anchor-count")
        val state = MarginaliaShelfState(cache, cache.privateReadRevocations.value, { true }, true) {}
        val note = marginNotes(listOf(laps), mapOf("marginalia.EARTH_LAPS" to "{km}: {laps} laps."), strings).single()
        assertEquals(0, state.shelfItemCount)
        state.loading = true
        assertEquals(1, state.shelfItemCount)
        state.notes = List(4) { note }
        assertEquals(3, state.shelfItemCount) // heading and two pairs
        state.notes = List(7) { note }
        assertEquals(4, state.shelfItemCount) // heading, two pairs, expand action
        state.expanded = true
        assertEquals(6, state.shelfItemCount) // heading, four pairs, collapse action
        state.loading = false
        assertEquals(0, state.shelfItemCount)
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

    @Test fun definitiveRefusalSurvivesPresentationReplacementAndNeedsOneExplicitRetry() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "marginalia-single")
        val reader = MarginaliaReader(cache, backgroundScope)
        val stamp = cache.privateReadRevocations.value
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldDisconnected = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        var calls = 0
        var firstCurrent = true
        suspend fun refusal(): MarginaliaSummaryDto {
            calls++
            started.complete(Unit)
            release.await()
            throw ApiCallException(403, "Forbidden")
        }
        try {
            val first = async { reader.read(Any(), null, stamp, { true }, { firstCurrent }, ::refusal) }
            started.await()
            firstCurrent = false
            first.cancelAndJoin()
            val replacement = async { reader.read(Any(), null, stamp, { true }, { true }, ::refusal) }
            testScheduler.runCurrent()
            assertEquals(1, calls, "History hydration replaced the presentation, not its owned HTTP request.")
            release.complete(Unit)
            assertEquals(MarginaliaLoad.Failed, replacement.await())
            assertTrue(cache.privateReadDenied(MARGINALIA_SCOPE))
            assertTrue(OfflineReadCache(settings, "marginalia-single").privateReadDenied(MARGINALIA_SCOPE))
            val deniedStamp = cache.privateReadRevocations.value
            assertEquals(MarginaliaLoad.Failed, reader.read(Any(), null, deniedStamp, { true }, { true }, ::refusal))
            assertEquals(1, calls)

            val retry = Any()
            assertEquals(MarginaliaLoad.Failed, reader.read(Any(), retry, deniedStamp, { true }, { true }, ::refusal))
            assertEquals(MarginaliaLoad.Failed, reader.read(Any(), retry, cache.privateReadRevocations.value,
                { true }, { true }, ::refusal))
            assertEquals(2, calls, "A failed explicit retry cannot be replayed by another refresh.")
            val fresh = Json.decodeFromString(MarginaliaSummaryDto.serializer(),
                """{"availability":"EMPTY","asOf":"2025-01-01","facts":[],"coverage":{"eligibleFlights":0,
                "resolvedFlights":0,"timedFlights":0,"airports":0,"airportsWithCountry":0,
                "airportsWithIsland":0,"airportsWithCityAndContinent":0}}""")
            val restored = assertIs<MarginaliaLoad.Ready>(reader.read(Any(), Any(), cache.privateReadRevocations.value,
                { true }, { true }) { calls++; fresh })
            assertEquals(fresh, restored.summary)
            assertTrue(restored.stamp.currentFor(cache.privateReadRevocations.value, MARGINALIA_SCOPE))
            assertFalse(OfflineReadCache(settings, "marginalia-single").privateReadDenied(MARGINALIA_SCOPE))
            assertEquals(3, calls)
        } finally {
            OfflineMode.disconnected.value = oldDisconnected
        }
    }

    @Test fun lateRefusalFromRetiredAccountDoesNotChangeNewOwner() = runTest {
        val cache = OfflineReadCache(MapSettings(), "marginalia-old-owner")
        val reader = MarginaliaReader(cache, backgroundScope)
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val oldLogin = GoogleLoginGeneration("same-subject")
        var login = oldLogin
        fun owner() = login === oldLogin
        val oldDisconnected = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        try {
            val old = async {
                reader.read(Any(), null, cache.privateReadRevocations.value, { owner() }, { owner() }) {
                    entered.complete(Unit)
                    release.await()
                    throw ApiCallException(403, "Forbidden")
                }
            }
            entered.await()
            login = GoogleLoginGeneration("same-subject")
            release.complete(Unit)
            assertEquals(MarginaliaLoad.Failed, old.await())
            assertFalse(cache.privateReadDenied(MARGINALIA_SCOPE))
        } finally {
            OfflineMode.disconnected.value = oldDisconnected
        }
    }

    @Test fun retiredLoginCannotClearDurableMarginaliaDenialDuringMarkerConfirmation() = runTest {
        val settings = MapSettings()
        val backing = SettingsCacheStorage(settings)
        val entered = CompletableDeferred<Unit>()
        val proceed = CompletableDeferred<Unit>()
        var hold = false
        val storage = object : OfflineCacheStorage by backing {
            override suspend fun awaitPersistence() {
                if (hold) {
                    hold = false
                    entered.complete(Unit)
                    proceed.await()
                }
            }
        }
        val cache = OfflineReadCache(storage, "marginalia-marker-login")
        assertTrue(cache.resolvePrivateRead(MARGINALIA_SCOPE, cache.beginPrivateRead(MARGINALIA_SCOPE), false))
        val oldLogin = GoogleLoginGeneration("same-subject")
        var login = oldLogin
        hold = true
        val grant = async {
            cache.resolvePrivateRead(MARGINALIA_SCOPE, cache.beginPrivateRead(MARGINALIA_SCOPE), true,
                grantCurrent = { login === oldLogin })
        }
        entered.await()
        login = GoogleLoginGeneration("same-subject")
        proceed.complete(Unit)
        assertFalse(grant.await())
        assertTrue(cache.privateReadDenied(MARGINALIA_SCOPE))
        assertTrue(OfflineReadCache(settings, "marginalia-marker-login").privateReadDenied(MARGINALIA_SCOPE))
        val current = login
        assertTrue(cache.resolvePrivateRead(MARGINALIA_SCOPE, cache.beginPrivateRead(MARGINALIA_SCOPE), true,
            grantCurrent = { login === current }))
        assertFalse(OfflineReadCache(settings, "marginalia-marker-login").privateReadDenied(MARGINALIA_SCOPE))
    }

    @Test fun failedTemplateIsTerminalForOverviewAnchorAndExplicitRetryCanRecover() = runTest {
        val cache = OfflineReadCache(MapSettings(), "marginalia-template")
        val wasDisconnected = OfflineMode.disconnected.value
        OfflineMode.disconnected.value = false
        try {
            val state = MarginaliaShelfState(cache, cache.privateReadRevocations.value, { true }, true) {}
            val summary = Json.decodeFromString(MarginaliaSummaryDto.serializer(),
                """{"availability":"EMPTY","asOf":"2025-01-01","facts":[],"coverage":{"eligibleFlights":0,
                "resolvedFlights":0,"timedFlights":0,"airports":0,"airportsWithCountry":0,
                "airportsWithIsland":0,"airportsWithCityAndContinent":0}}""")
            val ready = MarginaliaLoad.Ready(summary, cache.privateReadRevocations.value)
            state.updateLoadPresentation(ready, true, true, false, false)
            assertTrue(state.loading)
            state.updateLoadPresentation(ready, true, true, false, true)
            assertTrue(state.failed)
            assertFalse(state.loading)
            state.updateLoadPresentation(ready, true, true, true, false)
            assertFalse(state.failed)
            assertFalse(state.loading)
            state.retire()
            state.updateLoadPresentation(ready, false, true, false, true)
            assertFalse(state.failed)
            assertFalse(state.loading)
        } finally {
            OfflineMode.disconnected.value = wasDisconnected
        }
    }

    @Test fun evidenceOpensItsOwnRecord() {
        assertEquals(AppRoute.FlightDetail("f1"), marginRoute(MarginEvidence(EvidenceKind.FLIGHT, "f1")))
        assertEquals(AppRoute.EntityCard("a1"), marginRoute(MarginEvidence(EvidenceKind.AIRPORT, "a1")))
        assertEquals(AppRoute.EntityCard("c1"), marginRoute(MarginEvidence(EvidenceKind.COUNTRY, "c1")))
    }
}
