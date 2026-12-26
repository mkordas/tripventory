package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import kotlinx.serialization.builtins.ListSerializer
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
    fun `returns null gracefully when cached payload is corrupt`() {
        val storage = InMemoryCacheStorage()
        storage.putString("tripventory.cache.local.top_sights", "{corrupt-json")
        val cache = OfflineReadCache(storage, namespace = "local")

        assertNull(cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }
}
