package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.offline.airports.MapStorage
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class OfflineReadCacheMigrationTest {
    private val sample = TopSightsProgressDto("TOP_1000_SIGHTS", 15, listOf("sight-1", "sight-5"))
    private val legacyKey = "tripventory.cache.acct-a.${OfflineReadCache.KEY_TOP_SIGHTS}"

    @Test
    fun `a legacy single-entry value is readable once, copied to the chunked store and deleted`() {
        val storage = MapStorage()
        storage.putString(legacyKey, Json.encodeToString(TopSightsProgressDto.serializer(), sample))
        val cache = OfflineReadCache(storage, namespace = "acct-a")

        assertEquals(sample, cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))

        assertNull(storage.getStringOrNull(legacyKey), "legacy key is removed after migration")
        assertEquals(sample, cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }

    @Test
    fun `a corrupt legacy value is dropped and reads as nothing`() {
        val storage = MapStorage()
        storage.putString(legacyKey, "{corrupt-json")
        val cache = OfflineReadCache(storage, namespace = "acct-a")

        assertNull(cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
        assertNull(storage.getStringOrNull(legacyKey))
    }

    @Test
    fun `a save returns Stored and removes any legacy copy`() {
        val storage = MapStorage()
        storage.putString(legacyKey, "{}")
        val cache = OfflineReadCache(storage, namespace = "acct-a")

        assertEquals(LocalWriteResult.Stored, cache.save(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer(), sample))

        assertNull(storage.getStringOrNull(legacyKey))
        assertEquals(sample, cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }

    @Test
    fun `a save that exceeds the quota is reported and the previous copy is kept`() {
        val storage = MapStorage()
        val cache = OfflineReadCache(storage, namespace = "acct-a")
        cache.save(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer(), sample)
        storage.capacityChars = storage.usedChars() + 10
        val bigger = TopSightsProgressDto("TOP_1000_SIGHTS", 999, (1..5_000).map { "sight-$it" })

        val result = cache.save(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer(), bigger)

        assertIs<LocalWriteResult.QuotaExceeded>(result)
        assertEquals(sample, cache.load(OfflineReadCache.KEY_TOP_SIGHTS, TopSightsProgressDto.serializer()))
    }

    @Serializable
    private data class Ratio(val value: Double)

    @Test
    fun `a value that cannot be encoded is reported as a failed write instead of thrown`() {
        val cache = OfflineReadCache(MapStorage(), namespace = "acct-a")

        val result = cache.save(OfflineReadCache.KEY_TOP_SIGHTS, Ratio.serializer(), Ratio(Double.NaN))

        assertIs<LocalWriteResult.Failed>(result)
    }
}
