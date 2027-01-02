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
import kotlinx.coroutines.CompletableDeferred

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OverviewPeriodReceiptTest {
    @Test
    fun `a live overview can confirm a late index without replacing the generation or blocking another save`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            var waits = 0
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean {
                // Foreground retirement now has its own exact receipt; this gate targets only the period index.
                if (keys.none { "overview_period_keys" in it }) return true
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
                override suspend fun awaitPersistenceFor(keys: Set<String>) = if (keys.any { "overview_period_keys" in it }) gate.await() else true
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
    fun `account observer confirms a slow original index without writing a new generation`() = runTest {
        val gate = CompletableDeferred<Boolean>()
        val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
            override suspend fun awaitPersistenceFor(keys: Set<String>) = if (keys.any { "overview_period_keys" in it }) gate.await() else true
        }
        val events = mutableListOf<Pair<String, LocalWriteResult>>()
        val cache = OfflineReadCache(storage, namespace = "A", onSave = { key, result -> events += key to result })
        val key = "overview_stats_v3_all"
        val payload = io.tripventory.shared.api.OverviewStatsDto(flights = 1)
        val codec = io.tripventory.shared.api.OverviewStatsDto.serializer()
        val attempt = cache.beginOverviewRead(OverviewReadIdentity.Stats(io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime))
        val saving = async {
            cache.persistOwnedOverview(attempt, payload, { true }) { observe -> backgroundScope.launch { observe() } }
        }
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), saving.await())
        assertNull(cache.load(key, codec))
        val root = "tripventory.store.cache.A.overview_period_keys.manifest"
        val generation = requireNotNull(storage.getStringOrNull(root))
        assertTrue(cache.overviewUnconfirmed.value.isNotEmpty())
        assertTrue(events.none { it.second is LocalWriteResult.Failed }, "Pending receipt does not fabricate a failure")
        gate.complete(true)
        runCurrent()
        assertEquals(generation, storage.getStringOrNull(root))
        assertEquals(LocalWriteResult.Stored,
            events.last { it.first == OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS }.second)
        assertEquals(payload, cache.load(key, codec))
    }

    @Test
    fun `late index observer cannot publish after owner retirement or a real failed transaction`() = runTest {
        for (scenario in listOf("owner", "newer", "account", "cancel", "failed", "replaced")) {
            val gate = CompletableDeferred<Boolean>()
            val storage = object : OfflineCacheStorage by InMemoryCacheStorage() {
                override suspend fun awaitPersistenceFor(keys: Set<String>) = if (keys.any { "overview_period_keys" in it }) gate.await() else true
            }
            val events = mutableListOf<Pair<String, LocalWriteResult>>()
            val cache = OfflineReadCache(storage, namespace = "A", onSave = { key, result -> events += key to result })
            val key = "overview_stats_v3_all"
            val payload = io.tripventory.shared.api.OverviewStatsDto(flights = 1)
            val codec = io.tripventory.shared.api.OverviewStatsDto.serializer()
            val attempt = cache.beginOverviewRead(OverviewReadIdentity.Stats(io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime))
            var owner = true
            var late: kotlinx.coroutines.Job? = null
            val saving = async {
                cache.persistOwnedOverview(attempt, payload, { owner }) { observe -> backgroundScope.launch { observe() }.also { if (late == null) late = it } }
            }
            advanceTimeBy(4_000)
            runCurrent()
            assertEquals(LocalWriteResult.Failed("period-receipt-unconfirmed"), saving.await(), scenario)
            assertNull(cache.load(key, codec), scenario)
            when (scenario) {
                "owner" -> owner = false
                "newer" -> cache.beginOverviewRead(OverviewReadIdentity.Stats(io.tripventory.shared.domain.analytics.AnalyticsPeriod.Lifetime))
                "account" -> cache.clearAll()
                "cancel" -> requireNotNull(late).cancel()
                "replaced" -> cache.save(OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS,
                    SetSerializer(String.serializer()), setOf(key, "overview_stats_v3_2020"))
            }
            gate.complete(scenario != "failed")
            runCurrent()
            if (scenario == "replaced") {
                assertEquals(payload, cache.load(key, codec), "A newer exact index retaining the key is a valid witness")
            } else assertNull(cache.load(key, codec), scenario)
            if (scenario == "failed") assertEquals(LocalWriteResult.Failed("period-index-receipt"),
                events.last { it.first == OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS }.second)
        }
    }
}
