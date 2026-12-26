package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrivateAirportProjectionTest {
    @Test
    fun coalescedDenyAndRegrantCannotRestoreOldFleetOrRouteProjection() = runTest {
        val settings = MapSettings()
        val cache = OfflineReadCache(settings, "traveller")
        val key = OfflineReadCache.KEY_FLIGHTS
        val old = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, listOf("SP-OLD", "KRK–FRA"))
        assertEquals(listOf("SP-OLD", "KRK–FRA"), old.visible(cache, privateFlightProjectionKeys))
        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        assertNull(old.visible(cache, privateFlightProjectionKeys))
        val granted = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, granted, true, listOf(key)))
        // Even if Compose did not observe the intervening denial, its stamp changed.
        assertNull(old.visible(cache, privateFlightProjectionKeys))
        val fresh = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, listOf("SP-NEW", "KRK–CDG"))
        assertEquals(listOf("SP-NEW", "KRK–CDG"), fresh.visible(cache, privateFlightProjectionKeys))
        assertNull(fresh.visible(OfflineReadCache(settings, "other-account"), privateFlightProjectionKeys))
        cache.clearAll()
        assertNull(fresh.visible(cache, privateFlightProjectionKeys))
    }

    @Test
    fun flightOnlyProjectionUsesItsOwnScopesWhileAirportShelfUsesCombinedHistory() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller")
        val old = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, "private")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        assertEquals("private", old.visible(cache, privateFlightProjectionKeys))
        assertNull(old.visible(cache, privateAirportHistoryKeys))
    }
}
