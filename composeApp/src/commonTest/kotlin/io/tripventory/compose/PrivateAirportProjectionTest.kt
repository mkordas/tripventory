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
    fun coalescedAirportHistoryDenialCannotRestorePreviousOverviewRarestOrSetProgress() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller")
        val first = io.tripventory.shared.api.AirportSnapshotEntryDto(
            geoEntityId = "airport-first", iataCode = "KRK", name = "First", lifecycleStatus = "ACTIVE",
            annualPassengers = 100_000, rarityTier = "RARE",
        )
        val second = first.copy(geoEntityId = "airport-second", iataCode = "FRA", name = "Second", annualPassengers = 1_000_000)
        val airports = listOf(first, second)
        fun project(visited: Set<String>) = PrivateHistoryProjection(
            cache, cache.privateReadRevocations.value, buildOverviewAirportProjection(airports, visited),
        )

        val before = project(setOf(first.geoEntityId))
        val old = requireNotNull(before.visible(cache, privateAirportHistoryKeys))
        assertEquals(first, old.rarest)
        assertEquals(listOf(first), old.sets.single().visited)

        // Combined airport data also depends on visits, not just flight history.
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        val granted = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, granted, true, listOf(key)))
        // No composition is required in between; the old projection is still invalid.
        assertNull(before.visible(cache, privateAirportHistoryKeys))

        val restored = requireNotNull(project(setOf(second.geoEntityId)).visible(cache, privateAirportHistoryKeys))
        assertEquals(second, restored.rarest)
        assertEquals(listOf(second), restored.sets.single().visited)
        assertEquals(setOf(first, second), restored.sets.single().members.toSet())
    }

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
