package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CompletableDeferred

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OverviewPeriodReceiptTest {
    @Test
    fun `a live overview can confirm a late index without replacing the generation or blocking another save`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            var waits = 0
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                waits++
                return gate.await()
            }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "overview_stats_v3_all"
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val codec = TopSightsProgressDto.serializer()
        val attempt = cache.beginPrivateRead(key)
        val saving = async { cache.saveOverviewPeriod(key, codec, payload) { cache.currentPrivateRead(key, attempt) } }
        advanceTimeBy(2_650)
        runCurrent()
        assertFalse(saving.isCompleted)
        assertNull(cache.load(key, codec))
        val root = "tripventory.store.cache.A.overview_period_keys.manifest"
        val generation = requireNotNull(storage.getStringOrNull(root))
        val next = cache.beginPrivateRead(key)
        val newer = async { cache.saveOverviewPeriod(key, codec, payload.copy(totalCount = 2)) { cache.currentPrivateRead(key, next) } }
        runCurrent()
        assertEquals(3, storage.waits, "Newer save must not wait on the first receipt lock")
        assertEquals(generation, storage.getStringOrNull(root))
        gate.complete(true)
        assertEquals(LocalWriteResult.Failed("denied"), saving.await())
        assertEquals(LocalWriteResult.Stored, newer.await())
        assertEquals(payload.copy(totalCount = 2), cache.load(key, codec))
    }

    @Test
    fun `delayed overview publication requires the original owner generation and account`() = runTest {
        for (scenario in listOf("late", "timeout", "account", "cancel", "replaced")) {
            val gate = CompletableDeferred<Boolean>()
            val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
                override suspend fun awaitPersistenceFor(keys: Set<String>) = gate.await()
            }
            val cache = OfflineReadCache(storage, namespace = "A")
            val key = "overview_stats_v3_all"
            val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
            val codec = TopSightsProgressDto.serializer()
            val saving = async { cache.saveOverviewPeriod(key, codec, payload) { true } }
            advanceTimeBy(3_358)
            runCurrent()
            assertFalse(saving.isCompleted)
            assertNull(cache.load(key, codec))
            when (scenario) {
                "account" -> cache.clearAll()
                "cancel" -> saving.cancel()
                "timeout" -> { advanceTimeBy(642); runCurrent(); assertTrue(saving.isCompleted) }
                "replaced" -> cache.save(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS, SetSerializer(String.serializer()), setOf(key))
            }
            gate.complete(true)
            runCurrent()
            if (scenario == "late") {
                assertEquals(LocalWriteResult.Stored, saving.await())
                assertEquals(payload, cache.load(key, codec))
            } else {
                if (scenario == "cancel") assertTrue(saving.isCancelled)
                else assertTrue(saving.await() is LocalWriteResult.Failed, scenario)
                assertNull(cache.load(key, codec), scenario)
            }
        }
    }

    @Test
    fun `a live screen resumes the exact index receipt after the foreground budget without accepting stale data`() = runTest {
        for (scenario in listOf("confirmed", "rejected", "owner", "account", "cancel", "replaced", "timeout")) {
            val receipt = CompletableDeferred<Boolean>()
            val backing = InMemoryCacheStorage()
            val storage = object : OfflineCacheStorage by backing {
                override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                    assertTrue(keys.size == 2 && keys.all { it.startsWith("tripventory.store.cache.A.overview_period_keys.") })
                    return receipt.await()
                }
            }
            val key = "overview_stats_v3_all"
            val root = "tripventory.store.cache.A.overview_period_keys.manifest"
            val codec = TopSightsProgressDto.serializer()
            val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
            val events = mutableListOf<LocalWriteResult>()
            val cache = OfflineReadCache(storage, namespace = "A", onSave = { event, result ->
                if (event == key) events += result
            })
            val scopeAttempt = cache.beginPrivateRead("overview-stats")
            val periodAttempt = cache.beginPrivateRead(key)
            var observer: Job? = null
            val saving = async {
                cache.saveOverviewPeriod(key, codec, payload, launchLateReceipt = { observe ->
                    launch { observe() }.also { observer = it }
                }) {
                    cache.currentPrivateRead("overview-stats", scopeAttempt) && cache.currentPrivateRead(key, periodAttempt)
                }
            }
            advanceTimeBy(4_001)
            runCurrent()
            assertTrue(observer?.isActive == true)
            assertNull(cache.load(key, codec))
            assertTrue(events.isEmpty(), "An outstanding transaction is not yet a failed or successful write")
            val generation = requireNotNull(storage.getStringOrNull(root))
            advanceTimeBy(3_000)
            runCurrent()
            assertNull(cache.load(key, codec))
            when (scenario) {
                "owner" -> cache.beginPrivateRead("overview-stats")
                "account" -> cache.clearAll()
                "cancel" -> observer?.cancel()
                "replaced" -> cache.save(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS, SetSerializer(String.serializer()), setOf(key))
                "timeout" -> { advanceTimeBy(17_000); runCurrent() }
            }
            receipt.complete(scenario != "rejected")
            runCurrent()
            assertEquals(LocalWriteResult.Failed("period-index-unconfirmed"), saving.await())
            if (scenario == "confirmed") {
                assertEquals(generation, storage.getStringOrNull(root))
                assertEquals(payload, cache.load(key, codec))
                assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Stored), events)
            } else {
                assertNull(cache.load(key, codec), scenario)
                assertFalse(LocalWriteResult.Stored in events, scenario)
                if (scenario in listOf("rejected", "timeout")) assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Failed("period-index")), events)
            }
        }
    }
}
