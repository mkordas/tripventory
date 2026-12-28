package io.tripventory.shared.offline

import io.tripventory.shared.api.OverviewStatsDto
import io.tripventory.shared.offline.store.ChunkedLocalStore
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewCacheRecoveryTest {
    private class Storage : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        var refuseWritesFor: String? = null
        var refuseDeletesFor: String? = null
        var holdNextMarker = false
        var holdNextPayloadFor: String? = null
        var hideManifestFor: String? = null
        private var holdFlush = false
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        override fun getStringOrNull(key: String) = if (key.endsWith(".manifest") &&
            hideManifestFor?.let(key::contains) == true) null else values[key]
        override fun putString(key: String, value: String) {
            if (refuseWritesFor?.let(key::contains) == true) error("test write refusal")
            values[key] = value
            if (key.endsWith(".manifest") && hideManifestFor?.let(key::contains) == true) hideManifestFor = null
            if (holdNextPayloadFor?.let(key::contains) == true) {
                holdNextPayloadFor = null
                holdFlush = true
            }
            if (holdNextMarker && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                holdNextMarker = false
                holdFlush = true
            }
        }
        override fun remove(key: String) {
            if (refuseDeletesFor?.let(key::contains) == true) error("test removal refusal")
            values.remove(key)
        }
        override suspend fun awaitPersistence() {
            if (holdFlush) {
                holdFlush = false
                entered.complete(Unit)
                release.await()
            }
        }
    }

    private val codec = OverviewStatsDto.serializer()
    private val a = "overview_stats_v3_2020"
    private val b = "overview_stats_v3_2021"
    private val c = "overview_stats_v3_through_2022"
    private val orphan = "overview_stats_v3_1999"
    private val fresh = OverviewStatsDto(year = 2020, flights = 7)
    private suspend fun grant(cache: OfflineReadCache, key: String = a, dto: OverviewStatsDto = fresh,
        current: () -> Boolean = { true }) = cache.grantOverviewRead(key,
        cache.beginPrivateRead(OVERVIEW_READ_SCOPE), cache.beginPrivateRead(key), dto, current)

    @Test
    fun `global refusal requires exact fresh period and durable retirement of every indexed source`() = runTest {
        val namespace = "overview-denied-recovery"
        val primary = Storage()
        val fallback = Storage()
        val original = OfflineReadCache(primary, namespace)
        assertEquals(LocalWriteResult.Stored, original.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020, flights = 1)))
        assertEquals(LocalWriteResult.Stored, original.saveOverviewPeriod(b, codec, OverviewStatsDto(year = 2021, flights = 2)))
        assertEquals(LocalWriteResult.Stored, OfflineReadCache(fallback, namespace)
            .saveOverviewPeriod(c, codec, OverviewStatsDto(through = 2022, flights = 3)))
        val orphanStore = ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$orphan")
        assertEquals(LocalWriteResult.Stored, orphanStore.write(Json.encodeToString(codec, OverviewStatsDto(year = 1999, flights = 99))))
        val cache = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        primary.refuseDeletesFor = b
        assertTrue(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE),
            false, cache.overviewPeriodKeys().toList()))
        // A surviving physical older payload is not a readable private cache.
        assertNull(cache.load(b, codec))
        assertNull(cache.load(c, codec))
        assertNull(cache.load(orphan, codec))
        assertFalse(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), true))
        assertFalse(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), true))
        assertTrue(cache.save(a, codec, fresh) is LocalWriteResult.Failed)
        assertEquals(OverviewReadGrant.Rejected, grant(cache, b, fresh))
        primary.refuseWritesFor = b
        assertEquals(OverviewReadGrant.Rejected, grant(cache))
        val deniedCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(deniedCold.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertNull(deniedCold.load(a, codec))
        assertNull(deniedCold.load(b, codec))
        assertNull(deniedCold.load(c, codec))
        primary.refuseDeletesFor = null
        primary.refuseWritesFor = null
        assertEquals(OverviewReadGrant.Recovered, grant(deniedCold))
        val reopened = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertFalse(reopened.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertEquals(fresh, reopened.load(a, codec))
        assertNull(reopened.load(b, codec))
        assertNull(reopened.load(c, codec))
        assertNull(reopened.load(orphan, codec))
        assertTrue(reopened.overviewPeriodKeys().containsAll(setOf(a, b, c)))
        assertEquals("null", ChunkedLocalStore(primary, "tripventory.store.cache.$namespace.$b").read())
        assertEquals("null", ChunkedLocalStore(fallback, "tripventory.store.cache.$namespace.$c").read())
        assertNull(OfflineReadCache(fallback, namespace).load(c, codec))
        // A failed optimistic manifest can disappear from the live platform view
        // while the actual old unindexed generation survives a cold reopen.
        primary.hideManifestFor = orphan
        primary.refuseWritesFor = orphan
        primary.refuseDeletesFor = orphan
        val newOrphan = OverviewStatsDto(year = 1999, flights = 9)
        assertTrue(reopened.saveOverviewPeriod(orphan, codec, newOrphan) is LocalWriteResult.Failed)
        primary.hideManifestFor = null
        val failedCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(orphan !in failedCold.overviewPeriodKeys())
        assertNull(failedCold.load(orphan, codec))
        assertEquals(OverviewStatsDto(year = 1999, flights = 99),
            Json.decodeFromString(codec, checkNotNull(orphanStore.read())))
        primary.refuseWritesFor = null
        primary.refuseDeletesFor = null
        assertEquals(LocalWriteResult.Stored, failedCold.saveOverviewPeriod(orphan, codec, newOrphan))
        val freshCold = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
        assertTrue(orphan in freshCold.overviewPeriodKeys())
        assertEquals(newOrphan, freshCold.load(orphan, codec))
    }

    @Test
    fun `period only grant does not clear unrelated period denial or rewrite ordinary data`() = runTest {
        val storage = Storage()
        val cache = OfflineReadCache(storage, "overview-one-period")
        val unrelated = OverviewStatsDto(year = 2021, flights = 2)
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020)))
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(b, codec, unrelated))
        assertEquals(OverviewReadGrant.Ordinary, grant(cache))
        assertTrue(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), false, listOf(a)))
        assertFalse(cache.resolvePrivateRead(a, cache.beginPrivateRead(a), true))
        assertNull(cache.load(a, codec))
        assertEquals(unrelated, cache.load(b, codec))
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(c, codec, OverviewStatsDto(through = 2022)))
        assertTrue(cache.resolvePrivateRead(c, cache.beginPrivateRead(c), false, listOf(c)))
        assertEquals(OverviewReadGrant.Recovered, grant(cache))
        val reopened = OfflineReadCache(storage, "overview-one-period")
        assertFalse(reopened.privateReadDenied(a))
        assertEquals(fresh, reopened.load(a, codec))
        assertEquals(unrelated, reopened.load(b, codec))
        assertTrue(reopened.privateReadDenied(c))
        assertNull(reopened.load(c, codec))
    }

    @Test
    fun `retired owner during final overview marker confirmation cannot authorize fresh or old figures`() = runTest {
        val storage = Storage()
        val cache = OfflineReadCache(storage, "overview-held-owner")
        assertEquals(LocalWriteResult.Stored, cache.saveOverviewPeriod(a, codec, OverviewStatsDto(year = 2020)))
        assertTrue(cache.resolvePrivateRead(OVERVIEW_READ_SCOPE, cache.beginPrivateRead(OVERVIEW_READ_SCOPE), false, listOf(a)))
        storage.holdNextMarker = true
        var current = true
        val pending = async { grant(cache, current = { current }) }
        storage.entered.await()
        current = false
        storage.release.complete(Unit)
        assertEquals(OverviewReadGrant.Rejected, pending.await())
        val reopened = OfflineReadCache(storage, "overview-held-owner")
        assertTrue(reopened.privateReadDenied(OVERVIEW_READ_SCOPE))
        assertNull(reopened.load(a, codec))
        assertEquals(OverviewReadGrant.Recovered, grant(reopened))
        assertEquals(fresh, OfflineReadCache(storage, "overview-held-owner").load(a, codec))
    }

    @Test
    fun `retired owner during orphan tombstone cannot publish index or old payload`() = runTest {
        val storage = Storage()
        val namespace = "overview-retired-orphan"
        val physical = ChunkedLocalStore(storage, "tripventory.store.cache.$namespace.$orphan")
        assertEquals(LocalWriteResult.Stored, physical.write(Json.encodeToString(codec, OverviewStatsDto(year = 1999, flights = 99))))
        val events = mutableListOf<Pair<String, LocalWriteResult>>()
        val cache = OfflineReadCache(storage, namespace, onSave = { key, result -> events += key to result })
        var current = true
        val dto = OverviewStatsDto(year = 1999, flights = 1)
        storage.holdNextPayloadFor = orphan
        val pending = async { cache.saveOverviewPeriod(orphan, codec, dto) { current } }
        storage.entered.await()
        current = false
        storage.release.complete(Unit)
        assertTrue(pending.await() is LocalWriteResult.Failed)
        val reopened = OfflineReadCache(storage, namespace)
        assertTrue(orphan !in reopened.overviewPeriodKeys())
        assertNull(reopened.load(orphan, codec))
        assertEquals("null", physical.read())
        assertFalse(events.any { it.first == orphan && it.second == LocalWriteResult.Stored },
            "Retiring an orphan is not a saved fresh overview copy")
        assertEquals(LocalWriteResult.Stored, reopened.saveOverviewPeriod(orphan, codec, dto))
        assertEquals(dto, OfflineReadCache(storage, namespace).load(orphan, codec))
    }
}
