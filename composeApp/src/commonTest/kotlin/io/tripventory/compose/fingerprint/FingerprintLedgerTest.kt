package io.tripventory.compose.fingerprint

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.TravelFingerprintCountryDto
import io.tripventory.shared.api.TravelFingerprintDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.LocalDate
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FingerprintLedgerTest {
    private val today = LocalDate(2026, 6, 10)
    private fun history(vararg entries: Pair<String, String?>, version: String = "v1") =
        TravelFingerprintDto(entries.map { (id, day) -> TravelFingerprintCountryDto(id, id, firstFrom = day, firstUntil = day) }, version)
    private val old = arrayOf<Pair<String, String?>>("a" to "2018-01-01", "b" to "2019-01-01")
    private fun OfflineReadCache.ledger() = FingerprintLedgerStore(this)
    private fun settings() = MapSettings()

    @Test
    fun theFirstSightOfAHistoryIsSilentEvenWhenItIsLarge() = runTest {
        val store = OfflineReadCache(settings(), "one").ledger()
        assertNull(store.observe(history(*old, "c" to "2026-06-09"), today))
        assertNull(store.observe(history(*old, "c" to "2026-06-09"), today))
    }

    @Test
    fun aRecentNewCountryIsCelebratedOnceAcrossRestartsRefreshesAndRetries() = runTest {
        val settings = settings()
        val store = OfflineReadCache(settings, "one").ledger()
        store.observe(history(*old), today)
        val grown = history(*old, "c" to "2026-06-09")
        val news = store.observe(grown, today)
        assertEquals(FingerprintNews(listOf("c"), true), news)
        // Not shown yet: a restart still knows about it.
        val restarted = OfflineReadCache(settings, "one").ledger()
        assertEquals(news, restarted.observe(grown, today))
        assertTrue(restarted.shown(news!!))
        assertFalse(restarted.shown(news))
        assertNull(restarted.observe(grown, today))
        assertNull(OfflineReadCache(settings, "one").ledger().observe(grown, today))
        assertEquals(news, restarted.latest())
    }

    @Test
    fun aRemovedAndRestoredCountryIsNotNewAgain() = runTest {
        val store = OfflineReadCache(settings(), "one").ledger()
        store.observe(history(*old), today)
        assertNull(store.observe(history(old[0]), today))
        assertNull(store.observe(history(*old), today))
    }

    @Test
    fun aCountryRemovedBeforeItWasShownIsForgotten() = runTest {
        val store = OfflineReadCache(settings(), "one").ledger()
        store.observe(history(*old), today)
        store.observe(history(*old, "c" to "2026-06-09"), today)
        assertNull(store.observe(history(*old), today))
    }

    @Test
    fun countingChoicesAreNeverAJourney() = runTest {
        val store = OfflineReadCache(settings(), "one").ledger()
        store.observe(history(*old), today)
        assertNull(store.observe(history(*old, "c" to "2026-06-09", version = "v2"), today))
        assertNull(store.observe(history(*old, version = "v3"), today))
        assertNull(store.observe(history(*old, "c" to "2026-06-09", version = "v3"), today))
        assertEquals(listOf("d"), store.observe(history(*old, "c" to "2026-06-09", "d" to "2026-06-10", version = "v3"), today)?.countryIds)
    }

    @Test
    fun olderUndatedAndPartlyRecentAdditionsStayQuiet() = runTest {
        val base = FingerprintLedger.next(null, history(*old), today)
        fun news(vararg entries: Pair<String, String?>) = FingerprintLedger.next(base, history(*entries), today).pending
        assertEquals(FingerprintNews(listOf("c"), false), news(old[0], "c" to "2018-06-01", old[1]))
        assertEquals(FingerprintNews(listOf("c"), false), news("c" to null, *old))
        assertEquals(FingerprintNews(listOf("c"), false), news(*old, "c" to "2024-06-01"))
        assertEquals(FingerprintNews(listOf("c", "d"), false), news(old[0], "c" to "2018-06-01", old[1], "d" to "2026-06-09"))
        assertEquals(FingerprintNews(listOf("c", "d"), true), news(*old, "c" to "2026-06-01", "d" to "2026-06-09"))
    }

    @Test
    fun aVisitKnownOnlyByItsMonthIsStillRecentWhileThatMonthLasts() = runTest {
        val base = FingerprintLedger.next(null, history(*old), today)
        val grown = history(*old).let { it.copy(countries = it.countries + TravelFingerprintCountryDto("c", "c", firstFrom = "2026-06-01", firstUntil = "2026-06-30")) }
        assertEquals(FingerprintNews(listOf("c"), true), FingerprintLedger.next(base, grown, today).pending)
    }

    @Test
    fun waitingNewsGrowIntoOneRevealInsteadOfAQueue() = runTest {
        val store = OfflineReadCache(settings(), "one").ledger()
        store.observe(history(*old), today)
        store.observe(history(*old, "c" to "2026-06-01"), today)
        assertEquals(FingerprintNews(listOf("c", "d"), true), store.observe(history(*old, "c" to "2026-06-01", "d" to "2026-06-09"), today))
    }

    @Test
    fun unconfirmedRevealLedgerNeverAuthorizesNewsOrAnimation() = runTest {
        val storage = object : io.tripventory.shared.offline.OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var failReceipt = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { if (failReceipt) error("synthetic receipt failure") }
        }
        val store = OfflineReadCache(storage, "ledger-receipt").ledger()
        assertNull(store.observe(history(*old), today))
        storage.failReceipt = true
        assertNull(store.observe(history(*old, "c" to "2026-06-09"), today))
        storage.failReceipt = false
        // The unconfirmed prior observation quietly rebuilt the baseline.
        assertNull(store.observe(history(*old, "c" to "2026-06-09"), today))
        val news = store.observe(history(*old, "c" to "2026-06-09", "d" to "2026-06-10"), today)
        assertEquals(FingerprintNews(listOf("d"), true), news)
        storage.failReceipt = true
        assertFalse(store.shown(news!!))
    }

    @Test
    fun accountsDoNotShareWhatTheyHaveSeen() = runTest {
        val settings = settings()
        val one = OfflineReadCache(settings, "one").ledger()
        val two = OfflineReadCache(settings, "two").ledger()
        one.observe(history(*old), today)
        assertNull(two.observe(history("x" to "2026-06-09"), today))
        assertNull(one.observe(history(*old), today))
        assertEquals(listOf("c"), one.observe(history(*old, "c" to "2026-06-09"), today)?.countryIds)
    }
}
