package io.tripventory.shared.offline

import io.tripventory.shared.api.TopSightsProgressDto
import io.tripventory.shared.api.CountryCandidateDto
import io.tripventory.shared.api.CountryHistoryProposalDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.offline.store.LocalWriteResult
import io.tripventory.shared.offline.store.MigratingStorage
import io.tripventory.shared.offline.store.PlatformUnavailableStorage
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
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

class OfflineOrdinaryCountryReceiptTest {
    @Test
    fun `ordinary country refresh does not wait for unrelated marker persistence`() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var hold = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
            override suspend fun awaitPersistence() {
                if (hold) { blocked.complete(Unit); release.await() }
            }
        }
        val cache = OfflineReadCache(storage, "independent-country")
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val codec = CountryProgressDto.serializer()
        val old = countryProgress("PL")
        val fresh = countryProgress("DE")
        cache.save(key, codec, old)
        storage.hold = true
        val unrelated = "entity:unrelated-country"
        val denial = async { cache.resolvePrivateRead(unrelated, cache.beginPrivateRead(unrelated), false) }
        blocked.await()
        try {
            val stale = cache.beginPrivateRead(key)
            val current = cache.beginPrivateRead(key)
            assertFalse(cache.grantCountryProgress(stale, old))
            val granted = async { cache.grantCountryProgress(current, fresh) }
            runCurrent()
            assertTrue(granted.isCompleted, "An already authorized country read must not wait for another denial marker")
            assertTrue(granted.await())
            assertEquals(fresh, cache.load(key, codec))
            val cancelled = cache.beginPrivateRead(key)
            launch {
                currentCoroutineContext().cancel()
                cache.grantCountryProgress(cancelled, old)
            }.join()
            assertEquals(fresh, cache.load(key, codec))
            assertFalse(cache.privateReadDenied(key))
            assertTrue(cache.privateReadDenied(unrelated))
        } finally { release.complete(Unit) }
        assertTrue(denial.await())
        val restored = OfflineReadCache(storage, "independent-country")
        assertTrue(restored.privateReadDenied(unrelated))
        assertEquals(fresh, restored.load(key, codec))
        assertNull(OfflineReadCache(storage, "other-country").load(key, codec))
    }

    @Test
    fun `ordinary allowed country response remains usable when offline persistence refuses writes`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            var refuse = false
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) {
                check(!refuse) { "injected unavailable storage" }
                values[key] = value
            }
            override fun remove(key: String) {
                check(!refuse) { "injected unavailable storage" }
                values.remove(key)
            }
        }
        val cache = OfflineReadCache(storage, "ordinary-country-refusal")
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val old = countryProgress("PL")
        val fresh = countryProgress("DE")
        cache.save(key, CountryProgressDto.serializer(), old)
        storage.refuse = true
        assertTrue(cache.grantCountryProgress(cache.beginPrivateRead(key), fresh))
        assertFalse(cache.privateReadDenied(key))
        assertTrue(cache.load(key, CountryProgressDto.serializer()) != fresh,
            "A failed local write is not a durable receipt for the fresh response")
    }

    private fun countryProgress(code: String) = CountryProgressDto(1, emptyList(),
        listOf(CountryItemDto(geoEntityId = code, name = code, mapKey = code, visited = true)))

}
