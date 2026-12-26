package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.launch
import kotlinx.coroutines.CompletableDeferred

private class InMemoryCacheStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class OfflineReadCacheTest {
    @Test
    fun `offline country proposals belong to one account and are cleared with its cache`() {
        val storage = InMemoryCacheStorage()
        val key = OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS
        val codec = ListSerializer(CountryHistoryProposalDto.serializer())
        val rows = listOf(CountryHistoryProposalDto("p1", CountryCandidateDto("c1", "Poland"), "UNKNOWN"))
        val cache = OfflineReadCache(storage, "sub-a")
        cache.save(key, codec, rows)
        assertEquals(rows, OfflineReadCache(storage, "sub-a").load(key, codec))
        assertNull(OfflineReadCache(storage, "sub-b").load(key, codec))
        cache.clearAll()
        assertNull(cache.load(key, codec))
    }

    @Test
    fun `round-trips cached payloads partitioned by account namespace`() {
        val storage = InMemoryCacheStorage()
        val userA = OfflineReadCache(storage, namespace = "sub-a")
        val userB = OfflineReadCache(storage, namespace = "sub-b")

        val sample = TopSightsProgressDto("TOP_1000_SIGHTS", 15, listOf("sight-1", "sight-5"))
        userA.save(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer(), sample)

        assertEquals(sample, userA.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
        assertNull(userB.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }

    @Test
    fun `authoritative denial persists by account and late success cannot restore it`() = runTest {
        val storage = InMemoryCacheStorage()
        val a = OfflineReadCache(storage, namespace = "A")
        val b = OfflineReadCache(storage, namespace = "B")
        val scope = "entity:airport"
        val stale = a.beginPrivateRead(scope)
        val fresh = a.beginPrivateRead(scope)
        assertTrue(a.resolvePrivateRead(scope, fresh, false))
        assertFalse(a.resolvePrivateRead(scope, stale, true))
        assertTrue(a.privateReadDenied(scope))
        assertFalse(b.privateReadDenied(scope))
        val restarted = OfflineReadCache(storage, namespace = "A")
        assertTrue(restarted.privateReadDenied(scope))
        val accepted = restarted.beginPrivateRead(scope)
        assertTrue(restarted.resolvePrivateRead(scope, accepted, true))
        assertFalse(OfflineReadCache(storage, namespace = "A").privateReadDenied(scope))
        a.clearAll()
        val next = a.beginPrivateRead(scope)
        assertFalse(a.currentPrivateRead(scope, stale))
        assertTrue(a.currentPrivateRead(scope, next))
    }

    @Test
    fun `authorization restoration stays denied until its marker is durable`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val sample = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        cache.save(key, TopSightsProgressDto.serializer(), sample)
        val reject = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, reject, false, listOf(key)))
        assertNull(cache.load(key, TopSightsProgressDto.serializer()))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val allow = cache.beginPrivateRead(key)
        val result = CompletableDeferred<Boolean>()
        launch { result.complete(cache.resolvePrivateRead(key, allow, true)) }
        runCurrent()
        assertTrue(cache.privateReadDenied(key))
        assertFalse(result.isCompleted)
        val otherScope = "entity:private"
        val other = cache.beginPrivateRead(otherScope)
        launch { cache.resolvePrivateRead(otherScope, other, false) }
        runCurrent()
        assertTrue(cache.privateReadDenied(otherScope))
        gate.complete(Unit)
        assertTrue(result.await())
        assertFalse(cache.privateReadDenied(key))
        assertTrue(cache.privateReadDenied(otherScope))
        runCurrent()
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(otherScope))
    }

    @Test
    fun `superseded or cancelled grant cannot clear durable denial without a new response`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "entity:airport"
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val attempt = cache.beginPrivateRead(key)
        val restored = CompletableDeferred<Boolean>()
        launch { restored.complete(cache.resolvePrivateRead(key, attempt, true)) }
        runCurrent()
        cache.beginPrivateRead(key) // Newer request has not obtained any response.
        gate.complete(Unit)
        assertFalse(restored.await())
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
        val cancelledGate = CompletableDeferred<Unit>()
        storage.gate = cancelledGate
        val cancelledAttempt = cache.beginPrivateRead(key)
        val job = launch { cache.resolvePrivateRead(key, cancelledAttempt, true) }
        runCurrent()
        job.cancel()
        runCurrent()
        cancelledGate.complete(Unit)
        job.join()
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
    }

    @Test
    fun `account cleanup fences a suspended overview period save`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "overview_stats_v3_all"
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        launch { cache.saveOverviewPeriod(key, TopSightsProgressDto.serializer(), payload) }
        runCurrent()
        cache.clearAll()
        gate.complete(Unit)
        runCurrent()
        val restarted = OfflineReadCache(storage, namespace = "A")
        assertNull(restarted.load(key, TopSightsProgressDto.serializer()))
        assertTrue(restarted.overviewPeriodKeys().isEmpty())
    }

    @Test
    fun `duplicate denial skips redundant disk writes only after persistence succeeded`() = runTest {
        var writes = 0
        var failWrite = true
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                    writes++
                    if (failWrite) throw IllegalStateException("storage full")
                }
                values[key] = value
            }
            override fun remove(key: String) { values.remove(key) }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val scope = "entity:airport"
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertTrue(cache.privateReadDenied(scope))
        val afterFailed = writes
        assertTrue(afterFailed > 0)
        failWrite = false
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        val afterPersisted = writes
        assertTrue(afterPersisted > afterFailed)
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertEquals(afterPersisted, writes)
        cache.clearAll()
        assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false))
        assertTrue(writes > afterPersisted)
    }

    @Test
    fun `failed stale grant compensation invalidates remembered durable marker`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var gate: CompletableDeferred<Unit>? = null
            var refuseMarkerWrites = false
            var markerWrites = 0
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                if (key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                    markerWrites++
                    if (refuseMarkerWrites) throw IllegalStateException("synthetic marker storage refusal")
                }
                values[key] = value
            }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() { gate?.await() }
        }
        val cache = OfflineReadCache(storage, namespace = "A")
        val key = "entity:airport"
        val payloadKey = OfflineReadCache.KEY_FLIGHTS
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        cache.save(payloadKey, TopSightsProgressDto.serializer(), payload)
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(payloadKey)))
        val gate = CompletableDeferred<Unit>()
        storage.gate = gate
        val stale = cache.beginPrivateRead(key)
        val saved = CompletableDeferred<Boolean>()
        launch { saved.complete(cache.resolvePrivateRead(key, stale, true, listOf(payloadKey))) }
        runCurrent() // The optimistic grant has written the empty marker but has not confirmed it.
        val next = cache.beginPrivateRead(key)
        storage.refuseMarkerWrites = true
        gate.complete(Unit)
        assertFalse(saved.await())
        assertTrue(cache.privateReadDenied(key))
        assertNull(cache.load(payloadKey, TopSightsProgressDto.serializer())) // fail closed on repair refusal
        val attempts = storage.markerWrites
        storage.refuseMarkerWrites = false
        assertTrue(cache.resolvePrivateRead(key, next, false, listOf(payloadKey)))
        assertTrue(storage.markerWrites > attempts, "a prior verified marker is no longer evidence")
        assertTrue(OfflineReadCache(storage, namespace = "A").privateReadDenied(key))
    }

    @Test
    fun `returns null gracefully when cached payload is corrupt`() {
        val storage = InMemoryCacheStorage()
        storage.putString("tripventory.cache.local.top_sights", "{corrupt-json")
        val cache = OfflineReadCache(storage, namespace = "local")

        assertNull(cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }
}
