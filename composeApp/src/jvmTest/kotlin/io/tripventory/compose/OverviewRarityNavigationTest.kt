package io.tripventory.compose

import io.tripventory.shared.api.RarestFindDto
import io.tripventory.shared.api.RarestFindKind
import io.tripventory.shared.api.RarestFindsDto
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OverviewRarityNavigationTest {
    private class MemoryStore : OfflineCacheStorage {
        private val values = mutableMapOf<String, String>()
        var failRarityPayload = false
        fun hasPhysicalRarity(): Boolean = values.keys.any { it.contains(OfflineReadCache.KEY_RAREST_FINDS) }
        private fun checkAvailable(key: String) {
            check(!failRarityPayload || !key.contains(OfflineReadCache.KEY_RAREST_FINDS)) { "storage unavailable" }
        }
        override fun getStringOrNull(key: String): String? = values[key]
        override fun putString(key: String, value: String) { checkAvailable(key); values[key] = value }
        override fun remove(key: String) { checkAvailable(key); values.remove(key) }
    }

    @Test
    fun `a coalesced refusal and fresh grant cannot restore the old anchor`() = runTest {
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val cache = OfflineReadCache(MemoryStore(), "rarity-owner")
        val anchor = OverviewRarityAnchor("root", 5, 120, cache, cache.privateReadRevocations.value)
        assertTrue(anchor.currentFor(cache))

        // No composition occurs between these actual authorization transitions.
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key),
            RarestFindsCache("en", "2020-05-01T10:00:00Z", RarestFindsDto(emptyList()))))
        assertFalse(cache.privateReadDenied(key))
        assertFalse(anchor.currentFor(cache))
        assertFalse(mayOpenOverviewRarity(true, false, true, anchor.currentFor(cache)))

        val fresh = OverviewRarityAnchor("root", 5, 120, cache, cache.privateReadRevocations.value)
        assertTrue(fresh.currentFor(cache))
        assertFalse(fresh.currentFor(OfflineReadCache(MemoryStore(), "rarity-owner")))
        cache.clearAll()
        assertFalse(fresh.currentFor(cache))
    }

    @Test
    fun `old rarest payload cannot be restamped after coalesced regrant of the same root`() = runTest {
        val key = OfflineReadCache.KEY_RAREST_FINDS
        val storage = MemoryStore()
        val cache = OfflineReadCache(storage, "rarity-payload")
        fun payload(name: String) = RarestFindsCache("en", "2020-05-01T10:00:00Z",
            RarestFindsDto(listOf(RarestFindDto("same-root", RarestFindKind.COUNTRY, name, RarityTier.MYTHIC))))
        val old = payload("Old evidence")
        cache.save(key, RarestFindsCache.serializer(), old)
        val rendered = assertNotNull(loadRarestFindsCache(cache, "en"))
        assertTrue(rendered.payloadCurrent(cache))
        assertEquals("Old evidence", rendered.cached?.result?.items?.single()?.name)

        // Keep the old chunks physically present and reject their replacement.
        storage.failRarityPayload = true
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertTrue(storage.hasPhysicalRarity(), "The injected deletion failure must leave older bytes physically present")
        assertFalse(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), true, listOf(key)))
        assertFalse(cache.grantRarestFinds(cache.beginPrivateRead(key), payload("Fresh evidence")))
        val reopenedDenied = OfflineReadCache(storage, "rarity-payload")
        assertTrue(reopenedDenied.privateReadDenied(key))
        assertNull(reopenedDenied.load(key, RarestFindsCache.serializer()))
        assertNull(loadRarestFindsCache(reopenedDenied, "en"))

        storage.failRarityPayload = false
        val freshData = payload("Fresh evidence")
        assertTrue(cache.grantRarestFinds(cache.beginPrivateRead(key), freshData))
        assertFalse(cache.privateReadDenied(key))
        assertFalse(rendered.payloadCurrent(cache))
        assertNull(rendered.visibleFor(cache).cached)
        assertNull(loadRarestFindsCache(cache, "en"))
        assertFalse(mayOpenOverviewRarity(true, false, true, rendered.payloadCurrent(cache)))

        val fresh = assertNotNull(stampedRarestFinds(cache, freshData, cache.privateReadRevocations.value, fresh = true))
        assertEquals("Fresh evidence", fresh.visibleFor(cache).cached?.result?.items?.single()?.name)
        assertTrue(mayOpenOverviewRarity(true, false, true, fresh.payloadCurrent(cache)))
        val reopened = OfflineReadCache(storage, "rarity-payload")
        assertFalse(reopened.privateReadDenied(key))
        assertEquals(freshData, loadRarestFindsCache(reopened, "en")?.cached)
    }

    @Test
    fun `a stale private trophy cannot navigate after denial or owner retirement`() {
        assertTrue(mayOpenOverviewRarity(true, false, true, true))
        assertFalse(mayOpenOverviewRarity(false, false, true, true))
        assertFalse(mayOpenOverviewRarity(true, true, true, true))
        assertFalse(mayOpenOverviewRarity(true, false, false, true))
        assertFalse(mayOpenOverviewRarity(true, false, true, false))
    }

    @Test
    fun `restore checks current ownership and actual movement after each suspension`() {
        val start = OverviewRarityScrollPosition(5, 120)
        assertTrue(mayRestoreOverviewRarity(true, false, start, start))
        assertFalse(mayRestoreOverviewRarity(false, false, start, start))
        assertFalse(mayRestoreOverviewRarity(true, true, start, start))
        assertFalse(mayRestoreOverviewRarity(true, false, start, OverviewRarityScrollPosition(5, 121)))
        assertFalse(mayRestoreOverviewRarity(true, false, start, OverviewRarityScrollPosition(6, 0)))
        // A not-yet-mounted list has no position to compare, but still needs current ownership.
        assertTrue(mayRestoreOverviewRarity(true, false, null, start))
        assertFalse(mayRestoreOverviewRarity(false, false, null, start))
    }
}
