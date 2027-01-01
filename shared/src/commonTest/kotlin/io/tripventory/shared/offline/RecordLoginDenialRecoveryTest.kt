package io.tripventory.shared.offline

import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RecordLoginDenialRecoveryTest {
    private class Storage : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        var holdNextMarker = false
        private var holdFlush = false
        override fun getStringOrNull(key: String) = values[key]
        override fun putString(key: String, value: String) {
            values[key] = value
            if (holdNextMarker && key.contains(OfflineReadCache.KEY_PRIVATE_READ_DENIALS)) {
                holdNextMarker = false
                holdFlush = true
            }
        }
        override fun remove(key: String) { values.remove(key) }
        override suspend fun awaitPersistence() {
            if (holdFlush) {
                holdFlush = false
                entered.complete(Unit)
                release.await()
            }
        }
    }

    @Test
    fun `retired owner cannot clear a fallback only refusal during marker flush`() = runTest {
        val key = OfflineReadCache.KEY_TOP_SIGHTS
        val codec = ListSerializer(SightCatalogItemDto.serializer())
        val old = listOf(SightCatalogItemDto(catalogEntryId = "c1", geoEntityId = "old", rank = 1,
            categoryCode = "PEAK", name = "Old sight", visited = true, latitude = 46.0, longitude = 8.0))
        val fresh = listOf(old.single().copy(geoEntityId = "fresh", name = "Fresh"))
        for (format in listOf("chunk-with-primary", "chunk-only", "single-only")) {
            val namespace = "record-legacy-owner-$format"
            val primary = Storage()
            val fallback = Storage()
            val unrelated = "unrelated-primary-denial"
            val initial = OfflineReadCache(primary, namespace)
            if (format == "chunk-with-primary")
                assertTrue(initial.resolvePrivateRead(unrelated, initial.beginPrivateRead(unrelated), false))
            if (format == "single-only") {
                val marker = "tripventory.cache.$namespace.${OfflineReadCache.KEY_PRIVATE_READ_DENIALS}"
                fallback.putString(marker, """["$key","other-fallback-denial"]""")
            } else {
                val unavailable = OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
                assertTrue(unavailable.resolvePrivateRead(key, unavailable.beginPrivateRead(key), false, listOf(key)))
            }
            assertFalse(initial.privateReadDenied(key))
            val returned = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
            assertTrue(returned.privateReadDenied(key))
            var current = true
            fallback.holdNextMarker = true
            val pending = async { returned.grantTopSights(returned.beginPrivateRead(key), old) { current } }
            fallback.entered.await()
            // The retiring owner's replacement and optimistic fallback-marker clear
            // may already exist physically, but primary must still witness the refusal.
            current = false
            fallback.release.complete(Unit)
            assertFalse(pending.await())
            val reopened = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
            assertTrue(reopened.privateReadDenied(key), format)
            assertNull(reopened.load(key, codec), format)
            assertTrue(reopened.grantTopSights(reopened.beginPrivateRead(key), fresh) { true }, format)
            val reopenedFinal = OfflineReadCache(MigratingStorage(primary, fallback), namespace)
            assertEquals(fresh, reopenedFinal.load(key, codec), format)
            if (format == "chunk-with-primary") assertTrue(reopenedFinal.privateReadDenied(unrelated))
            if (format == "single-only") assertTrue(OfflineReadCache(PlatformUnavailableStorage(fallback), namespace)
                .privateReadDenied("other-fallback-denial"))
        }
    }

    @Test
    fun `record refusal persists through successor read and failed physical removal`() = runTest {
        for (key in listOf(OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_ROAD_TRIPS,
            OfflineReadCache.KEY_DASHBOARD_SUMMARY, OfflineReadCache.KEY_FLIGHT_STATISTICS,
            OfflineReadCache.KEY_VISIT_TIMELINE, OfflineReadCache.KEY_COUNTRIES_PROGRESS)) {
            val namespace = "record-successor-$key"
            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val storage = object : OfflineCacheStorage {
                val values = mutableMapOf<String, String>()
                var hold = false
                var rejectRemoval = false
                override fun getStringOrNull(key: String) = values[key]
                override fun putString(key: String, value: String) { values[key] = value }
                override fun remove(name: String) {
                    if (rejectRemoval && (name.contains(".$key.") || name.endsWith(".$key"))) error("erase refused")
                    values.remove(name)
                }
                override suspend fun awaitPersistence() {
                    if (hold) { hold = false; entered.complete(Unit); release.await() }
                }
            }
            val cache = OfflineReadCache(storage, namespace)
            val codec = String.serializer()
            assertEquals(io.tripventory.shared.offline.store.LocalWriteResult.Stored, cache.save(key, codec, "old-private-record"))
            storage.hold = true
            val other = async { cache.resolvePrivateRead("unrelated", cache.beginPrivateRead("unrelated"), false) }
            entered.await()
            storage.rejectRemoval = true
            val refusal = async { cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)) }
            runCurrent()
            assertTrue(cache.privateReadDenied(key))
            assertNull(cache.load(key, codec))
            cache.beginPrivateRead(key)
            release.complete(Unit)
            other.await(); refusal.await()
            val reopened = OfflineReadCache(storage, namespace)
            assertTrue(reopened.privateReadDenied(key), key)
            assertNull(reopened.load(key, codec), key)
            assertFalse(reopened.resolvePrivateRead(key, reopened.beginPrivateRead(key), true), key)
        }
    }

}
