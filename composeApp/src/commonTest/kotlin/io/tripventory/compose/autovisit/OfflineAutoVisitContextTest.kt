package io.tripventory.compose.autovisit

import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineAutoVisitContextTest {
    @Test fun deniedHistoryBlocksEvenCachedCatalogueAndRetiresOldPermits() = runTest {
        val settings = MapSettings()
        val storage = SettingsCacheStorage(settings)
        val cache = OfflineReadCache(storage, "account")
        val outbox = OfflineOutbox(settings, "account")
        val store = PlaceLocalStore(storage)
        store.save(autoVisitSnapshot())
        val places = PlaceOfflineCatalogue(store, PlaceCatalogSync({ error("offline") }, store), Dispatchers.Unconfined)
        val context = OfflineAutoVisitContextSource(places, cache, outbox)
        assertNotNull(context.catalogue())
        val original = context.historyPermit()
        assertTrue(original())
        val key = OfflineReadCache.KEY_EXPLORE_STATE
        cache.resolvePrivateRead(key, cache.beginPrivateRead(key), allowed = false, evictOnFailure = listOf(key))
        assertFalse(original())
        val denied = context.historyPermit()
        assertFalse(denied())
        assertNull(context.catalogue())
        assertFailsWith<AutoVisitHistoryUnavailable> { context.exploreState() }
        assertTrue(cache.grantExploreState(cache.beginPrivateRead(key), ExploreStateDto("edition-1", "new", emptyList())) { true })
        assertTrue(context.historyPermit()())
        assertFalse(original())
        assertFalse(denied())
        assertNotNull(context.catalogue())
        assertEquals(emptyList(), outbox.pending())
        cache.clearAll()
        assertNull(context.catalogue())
        assertFailsWith<AutoVisitHistoryUnavailable> { context.exploreState() }
    }
}
