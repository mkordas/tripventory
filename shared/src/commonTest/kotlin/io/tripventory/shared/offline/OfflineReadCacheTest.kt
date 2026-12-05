package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class InMemoryCacheStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class OfflineReadCacheTest {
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
    fun `returns null gracefully when cached payload is corrupt`() {
        val storage = InMemoryCacheStorage()
        storage.putString("tripventory.cache.local.top_sights", "{corrupt-json")
        val cache = OfflineReadCache(storage, namespace = "local")

        assertNull(cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }
}
