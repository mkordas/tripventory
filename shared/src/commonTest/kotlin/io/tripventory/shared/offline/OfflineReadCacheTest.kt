package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext

internal class InMemoryCacheStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class OfflineReadCacheTest {
    @Test
    }

    @Test
    fun `stalled Overview index cannot delay timeline or durable denial and never confirms a copy`() = runTest {
        val namespace = "stalled-index"
        val indexKey = OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS
        val root = "tripventory.store.cache.$namespace.$indexKey"
        val pendingReceipt = CompletableDeferred<Boolean>()
        val entered = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistenceFor(keys: Set<String>): Boolean? {
                if ("$root.manifest" in keys) {
                    entered.complete(Unit)
                    return pendingReceipt.await()
                }
                return true
            }
        }
        val events = mutableListOf<LocalWriteResult>()
        val cache = OfflineReadCache(storage, namespace, onSave = { key, result -> if (key == indexKey) events += result })
        val key = "overview_stats_v3_all"
        val codec = TopSightsProgressDto.serializer()
        val payload = TopSightsProgressDto("TOP_1000_SIGHTS", 1, listOf("private"))
        val pending = async { cache.saveOverviewPeriod(key, codec, payload) }
        entered.await()
        assertTrue(events.isEmpty(), "Enqueue is not a durable copy")
        val timeline = OfflineReadCache.KEY_VISIT_TIMELINE
        val read = async { cache.grantVisitTimeline(cache.beginPrivateRead(timeline), emptyList()) }
        runCurrent()
        assertTrue(read.isCompleted)
        assertTrue(read.await())
        val denial = async { cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false) }
        runCurrent()
        assertTrue(denial.isCompleted)
        assertTrue(denial.await())
        assertTrue(cache.privateReadDenied(timeline))
        advanceTimeBy(4_001)
        assertEquals(LocalWriteResult.Failed("period-index"), pending.await())
        assertEquals(listOf<LocalWriteResult>(LocalWriteResult.Failed("period-index-receipt")), events)
        assertNull(cache.load(key, codec))
