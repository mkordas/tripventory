package io.tripventory.compose.overview

import io.tripventory.compose.OverviewSectionPrefs
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate

class MarginNoteSelectorTest {
    private class Fake(
        override val id: String,
        override val rotates: Boolean = false,
        private val result: () -> MarginNote? = { MarginNote(id, "Sentence $id") }
    ) : MarginNoteProvider {
        var reads = 0
        override suspend fun load(): MarginNote? {
            reads++
            return result()
        }
    }

    private val day = LocalDate(2026, 3, 1) // day-of-year 60
    private val empty = MarginNoteDayState()

    @Test
    fun fixedPriorityBeatsPoolAndFirstNonEmptyWins() = runTest {
        val first = Fake("first", result = { null })
        val second = Fake("second")
        val pool = Fake("pool", rotates = true)
        val note = MarginNoteSelector.select(listOf(pool, first, second), day, null)
        assertEquals("second", note?.providerId)
        assertEquals(0, pool.reads)
    }

    @Test
    fun poolRotatesByDayOfYear() {
        val pool = listOf("a", "b", "c").map { Fake(it, rotates = true) }
        assertEquals(listOf("a", "b", "c"), MarginNoteSelector.order(pool, 0).map { it.id })
        assertEquals(listOf("b", "c", "a"), MarginNoteSelector.order(pool, 1).map { it.id })
        assertEquals(listOf("a", "b", "c"), MarginNoteSelector.order(pool, 60).map { it.id })
    }

    @Test
    fun atMostThreeBoundedReads() = runTest {
        val providers = (1..5).map { Fake("p$it", result = { null }) }
        assertNull(MarginNoteSelector.select(providers, day, null))
        assertEquals(3, providers.sumOf { it.reads })
    }

    @Test
    fun allEmptyOrFailingHidesTheCard() = runTest {
        val providers = listOf(Fake("a", result = { null }), Fake("b", result = { error("offline") }), Fake("c", result = { MarginNote("c", " ") }))
        assertNull(MarginNoteSelector.resolve(true, providers, day, empty).note)
        assertNull(MarginNoteSelector.resolve(true, emptyList(), day, empty).note)
        assertNull(MarginNoteSelector.resolve(true, MarginNoteProviders.production, day, empty).note)
    }

    @Test
    fun todaysWinnerStaysFixedAndDateChangeResets() = runTest {
        val a = Fake("a")
        val b = Fake("b", rotates = true)
        val stateAfterB = MarginNoteDayState(date = day.toString(), providerId = "b")
        assertEquals("b", MarginNoteSelector.resolve(true, listOf(a, b), day, stateAfterB).note?.providerId)
        val tomorrow = LocalDate(2026, 3, 2)
        val next = MarginNoteSelector.resolve(true, listOf(a, b), tomorrow, stateAfterB)
        assertEquals("a", next.note?.providerId)
        assertEquals(tomorrow.toString(), next.state.date)
    }

    @Test
    fun dismissalLastsUntilTomorrowAndAccountsAreSeparate() = runTest {
        val a = Fake("a")
        val dismissed = MarginNoteDayState(date = day.toString(), dismissed = true)
        assertNull(MarginNoteSelector.resolve(true, listOf(a), day, dismissed).note)
        assertEquals(0, a.reads)
        assertNotNull(MarginNoteSelector.resolve(true, listOf(a), LocalDate(2026, 3, 2), dismissed).note)
        val storage = object : OfflineCacheStorage {
            val m = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = m[key]
            override fun putString(key: String, value: String) { m[key] = value }
            override fun remove(key: String) { m.remove(key) }
        }
        val cache = OfflineReadCache(storage, "u1")
        val store = MarginNoteDayStore(cache)
        val selected = dismissed.copy(providerId = "on-this-day", candidateId = "synthetic-activity-id")
        store.save(selected)
        assertEquals(selected, store.load())
        assertEquals(selected, MarginNoteDayStore(OfflineReadCache(storage, "u1")).load())
        assertEquals(empty, MarginNoteDayStore(OfflineReadCache(storage, "u2")).load())
        storage.putString("tripventory.cache.u3.${OfflineReadCache.KEY_MARGIN_NOTE_DAY}", "{broken")
        assertEquals(empty, MarginNoteDayStore(OfflineReadCache(storage, "u3")).load())
        cache.clearAll()
        store.save(selected)
        assertEquals(empty, store.load(), "Retired in-process store cannot recreate an erased candidate")
        assertEquals(empty, MarginNoteDayStore(OfflineReadCache(storage, "u1")).load())
    }

    @Test
    fun disabledSectionMakesZeroReads() = runTest {
        val a = Fake("a")
        assertNull(MarginNoteSelector.resolve(false, listOf(a), day, empty).note)
        assertEquals(0, a.reads)
        assertNull(MarginNoteSelector.resolve(true, listOf(a), day, empty, online = false).note)
        assertEquals(0, a.reads)
        assertTrue(OverviewSectionPrefs().showMarginNote)
    }

    @Test
    fun retiredLoadRejectsLateSuccessAndStopsFurtherReads() = runTest {
        var current = true
        val late = Fake("late") {
            current = false
            MarginNote("late", "Private old login")
        }
        val never = Fake("never")
        assertFailsWith<CancellationException> {
            MarginNoteSelector.resolve(true, listOf(late, never), day, empty, current = { current })
        }
        assertEquals(1, late.reads)
        assertEquals(0, never.reads)
        current = true
        assertEquals("never", MarginNoteSelector.resolve(true, listOf(never), day, empty, current = { current }).note?.providerId)
    }

    @Test
    fun failedDismissalPersistenceRemainsHiddenInCurrentAccountSession() {
        val storage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String): String? = null
            override fun putString(key: String, value: String) { error("Unavailable") }
            override fun remove(key: String) = Unit
        }
        val store = MarginNoteDayStore(OfflineReadCache(storage, "u1"))
        val dismissed = MarginNoteDayState(date = day.toString(), dismissed = true)
        store.save(dismissed)
        assertEquals(dismissed, store.load())
        assertEquals(empty, MarginNoteDayStore(OfflineReadCache(storage, "u2")).load())
    }

    @Test
    fun unreachableTransitionDuringReadStopsBeforeNextProducer() = runTest {
        val oldDisconnected = OfflineMode.disconnected.value
        val oldUnreachable = OfflineMode.unreachable.value
        OfflineMode.disconnected.value = false
        OfflineMode.unreachable.value = false
        try {
            val failed = Fake("failed") {
                OfflineMode.unreachable.value = true
                throw kotlinx.io.IOException("Synthetic unreachable")
            }
            val next = Fake("next")
            assertFailsWith<CancellationException> {
                MarginNoteSelector.resolve(true, listOf(failed, next), day, empty, current = ::marginNoteNetworkCurrent)
            }
            assertEquals(1, failed.reads)
            assertEquals(0, next.reads)
        } finally {
            OfflineMode.disconnected.value = oldDisconnected
            OfflineMode.unreachable.value = oldUnreachable
        }
    }

    @Test
    fun cancellationPropagatesAndKeepsAction() = runTest {
        val cancelling = Fake("x", result = { throw CancellationException("stop") })
        assertFailsWith<CancellationException> { MarginNoteSelector.select(listOf(cancelling), day, null) }
        val withAction = Fake("act", result = { MarginNote("act", "S", "E", MarginNoteAction("Open", AppRoute.Flights)) })
        assertEquals(AppRoute.Flights, MarginNoteSelector.select(listOf(withAction), day, null)?.action?.route)
    }
}
