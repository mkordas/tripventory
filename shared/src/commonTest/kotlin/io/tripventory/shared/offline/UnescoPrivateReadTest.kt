package io.tripventory.shared.offline

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnescoPrivateReadTest {
    @Test
    fun `retired UNESCO owner cannot clear a held durable grant marker`() = runTest {
        val key = OfflineReadCache.KEY_UNESCO_SIGHTS
        val ns = "unesco-grant-owner"
        val awaited = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var holdMarker = false
            var markerWrite = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                values[key] = value
                if (holdMarker && key.startsWith("tripventory.store.cache.$ns.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}.")) markerWrite = true
            }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (markerWrite) { awaited.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, ns)
        val old = UnescoProgressCache("en", "2027-01-01T00:00:00Z", listOf(
            io.tripventory.shared.api.SightCatalogItemDto("entry", "site", 1, "CULTURAL", "Site", visited = true,
                unescoRef = "1", unescoKind = "CULTURAL")))
        val next = old.copy(fetchedAt = "2027-01-02T00:00:00Z", items = old.items.map { it.copy(visited = false) })
        val codec = UnescoProgressCache.serializer()
        cache.save(key, codec, old)
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        val unrelated = "entity:protected"
        assertTrue(cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), false))
        storage.holdMarker = true
        var ownerCurrent = true
        val attempt = cache.beginPrivateRead(key)
        val pending = async { cache.grantUnescoSights(attempt, next) { ownerCurrent } }
        awaited.await()
        assertTrue(cache.privateReadDenied(key))
        ownerCurrent = false // No newer request, same cache epoch; only the exact login is retired.
        release.complete(Unit)
        assertFalse(pending.await())
        val reopened = OfflineReadCache(storage, ns)
        assertTrue(reopened.privateReadDenied(key))
        assertTrue(reopened.privateReadDenied(unrelated))
        assertNull(reopened.load(key, codec))
        assertTrue(reopened.grantUnescoSights(reopened.beginPrivateRead(key), next) { true })
        assertEquals(next, OfflineReadCache(storage, ns).load(key, codec))
        assertTrue(OfflineReadCache(storage, ns).privateReadDenied(unrelated))
    }

    @Test
    fun `observed refusal survives a newer transient read while its durable marker is waiting`() = runTest {
        val key = OfflineReadCache.KEY_UNESCO_SIGHTS
        val ns = "unesco-superseded-denial"
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            var refusePayloadClear = false
            fun payload(name: String) = name.startsWith("tripventory.store.cache.$ns.$key.") ||
                name == "tripventory.cache.$ns.$key"
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) {
                if (refusePayloadClear && payload(key)) error("synthetic undeletable roster")
                values.remove(key)
            }
            override suspend fun awaitPersistence() {
                if (hold) { blocked.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, ns)
        val codec = UnescoProgressCache.serializer()
        val old = UnescoProgressCache("en", "2027-01-01T00:00:00Z", listOf(
            io.tripventory.shared.api.SightCatalogItemDto("entry", "site", 1, "CULTURAL", "Site", visited = true,
                unescoRef = "1", unescoKind = "CULTURAL")))
        cache.save(key, codec, old)
        val physical = storage.values.filterKeys(storage::payload)
        assertTrue(physical.isNotEmpty())
        storage.hold = true
        storage.refusePayloadClear = true
        val unrelated = "entity:held"
        val holder = async { cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), false) }
        blocked.await()
        val observed = cache.beginPrivateRead(key)
        val denial = async { cache.resolvePrivateRead(key, observed, false, listOf(key)) }
        runCurrent()
        assertTrue(cache.privateReadDenied(key))
        assertNull(cache.load(key, codec))
        // New attempt experiences an ordinary transport failure: it never grants
        // access. It supersedes the old request identity, not the observed refusal.
        val newer = cache.beginPrivateRead(key)
        assertTrue(cache.currentPrivateRead(key, newer))
        assertEquals(physical, storage.values.filterKeys(storage::payload))
        release.complete(Unit)
        assertTrue(holder.await())
        assertFalse(denial.await()) // superseded response is not current UI evidence
        val cold = OfflineReadCache(storage, ns)
        assertTrue(cold.privateReadDenied(key))
        assertTrue(cold.privateReadDenied(unrelated))
        assertNull(cold.load(key, codec))
        assertEquals(physical, storage.values.filterKeys(storage::payload))
        // A real typed response remains the only route back to readable state.
        storage.refusePayloadClear = false
        assertTrue(cold.grantUnescoSights(cold.beginPrivateRead(key), old.copy(items = old.items.map { it.copy(visited = false) })) { true })
        assertEquals(false, OfflineReadCache(storage, ns).load(key, codec)?.items?.single()?.visited)
    }

}
