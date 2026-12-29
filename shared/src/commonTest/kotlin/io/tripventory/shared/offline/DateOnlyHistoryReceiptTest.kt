package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DateOnlyHistoryReceiptTest {
    @Test
    fun recoveryOnlyReportsSuccessForConfirmedCurrentHistory() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val events = mutableListOf<LocalWriteResult>()
        val key = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val cache = OfflineReadCache(storage, "recover", onSave = { source, result ->
            if (source == key) events += result
        })
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false))
        events.clear()
        storage.gate = CompletableDeferred()
        fun recover() = launch {
            assertTrue(!cache.grantDateOnlyFlightHistory(cache.beginPrivateRead(key), emptyList()))
        }
        val stalled = recover()
        advanceTimeBy(2_001)
        assertTrue(stalled.isCompleted)
        assertTrue(events.isEmpty())
        val stale = recover()
        runCurrent()
        assertTrue(events.isEmpty())
        val latest = cache.beginPrivateRead(key)
        storage.gate?.complete(Unit)
        stale.join()
        assertTrue(events.isEmpty())
        assertTrue(cache.grantDateOnlyFlightHistory(latest, emptyList()))
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
    }

    @Test
    fun onlyCurrentPrimaryHistoryReceiptCanClearAnEarlierWarning() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate = CompletableDeferred<Boolean>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                assertTrue(keys.any { it.endsWith(".manifest") } && keys.any { it.endsWith(".c0") })
                return gate.await()
            }
            override suspend fun awaitPersistence(): Unit = error("Unrelated writes must not block an exact receipt")
        }
        val events = mutableListOf<LocalWriteResult>()
        val key = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
        val cache = OfflineReadCache(storage, "repeat", onSave = { source, result ->
            if (source == key) events += result
        })
        var active = true
        fun refresh() = launch {
            cache.beginPrivateRead(key)
            cache.saveDateOnlyHistory(emptyList(), ownerCurrent = { active }) { block ->
                this@runTest.launch { block() }
            }
        }
        val first = refresh()
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(first.isCompleted)
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        val oldGate = storage.gate
        storage.gate = CompletableDeferred()
        val second = refresh()
        runCurrent()
        oldGate.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        advanceTimeBy(2_000)
        runCurrent()
        assertTrue(second.isCompleted)
        assertEquals(DateOnlyReceiptStatus.Pending, cache.dateOnlyReceipt.value.status)
        assertTrue(events.isEmpty())
        storage.gate.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.None, cache.dateOnlyReceipt.value.status)
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)

        storage.gate = CompletableDeferred()
        refresh()
        advanceTimeBy(2_000)
        runCurrent()
        active = false
        storage.gate.complete(true)
        runCurrent()
        assertEquals(DateOnlyReceiptStatus.Unconfirmed, cache.dateOnlyReceipt.value.status)
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
    }
}
