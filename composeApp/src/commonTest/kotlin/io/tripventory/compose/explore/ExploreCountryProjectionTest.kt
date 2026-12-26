package io.tripventory.compose.explore

import io.tripventory.compose.ApiCallException
import io.tripinventory.compose.autovisit.MapSettings
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.shared.api.CountryCategoryProgressDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreCountryProjectionTest {
    private fun progress(key: String) = CountryProgressDto(
        visitedCount = 1,
        categoryProgress = listOf(CountryCategoryProgressDto("UN_MEMBER_STATE", "n", "d", 1, 1, true)),
        countries = listOf(CountryItemDto(geoEntityId = key, name = key, mapKey = key,
            categoryCodes = listOf("UN_MEMBER_STATE"), visited = true)),
    )

    @Test
    fun definitiveCountryDenialRejectsHeldOlderReadAndDoesNotResurrectMapHighlights() = runTest {
        for (status in listOf(401, 403)) {
            val settings = MapSettings()
            val cache = OfflineReadCache(settings, "traveller-$status")
            val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
            val prior = requireNotNull(refreshExploreCountryProjection(cache) { progress("PL") })
            fun render() = ExploreUiState().withCountryProjection(prior.visible(cache, exploreCountryProjectionKeys))
            assertEquals(setOf("PL"), render().visitedCountryKeys)

            val entered = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val held = async {
                refreshExploreCountryProjection(cache) {
                    entered.complete(Unit)
                    release.await()
                    progress("FR")
                }
            }
            entered.await()
            assertNull(refreshExploreCountryProjection(cache) { throw ApiCallException(status, "denied") })
            assertTrue(cache.privateReadDenied(key))
            assertTrue(render().visitedCountryKeys.isEmpty())
            assertEquals(AtlasTerritoryOptions(), render().territoryOptions)
            assertNull(cachedExploreCountryProjection(OfflineReadCache(settings, "traveller-$status")))

            val fresh = requireNotNull(refreshExploreCountryProjection(cache) { progress("DE") })
            release.complete(Unit)
            assertNull(held.await())
            assertNull(prior.visible(cache, exploreCountryProjectionKeys))
            assertEquals(setOf("DE"), ExploreUiState().withCountryProjection(
                fresh.visible(cache, exploreCountryProjectionKeys)
            ).visitedCountryKeys)
            assertEquals(progress("DE"), cachedExploreCountryProjection(cache)?.visible(cache, exploreCountryProjectionKeys))
        }
    }

    @Test
    fun externalGrantCanRehydrateOnlyTheNewStampedCountryCache() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller-external")
        val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
        val old = requireNotNull(refreshExploreCountryProjection(cache) { progress("PL") })

        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        assertNull(cachedExploreCountryProjection(cache))
        assertNull(old.visible(cache, exploreCountryProjectionKeys))

        // A separate screen owns this successful read and updates its guarded cache.
        val granted = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, granted, true, listOf(key)))
        cache.save(key, CountryProgressDto.serializer(), progress("FR"))

        val rehydrated = requireNotNull(cachedExploreCountryProjection(cache))
        assertEquals(progress("FR"), rehydrated.visible(cache, exploreCountryProjectionKeys))
        assertNull(old.visible(cache, exploreCountryProjectionKeys))
    }

    @Test
    fun retryableFailureKeepsAuthorizedCachedMapProjection() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller")
        val prior = requireNotNull(refreshExploreCountryProjection(cache) { progress("PL") })
        assertNull(refreshExploreCountryProjection(cache) { throw ApiCallException(503, "retry") })
        assertEquals(progress("PL"), prior.visible(cache, exploreCountryProjectionKeys))
        assertEquals(progress("PL"), cachedExploreCountryProjection(cache)?.visible(cache, exploreCountryProjectionKeys))
    }
}
