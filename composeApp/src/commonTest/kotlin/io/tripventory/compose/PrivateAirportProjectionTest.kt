package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.builtins.ListSerializer
import io.tripventory.shared.api.VisitTimelineEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PrivateAirportProjectionTest {
    @Test
    fun firstAdmittedTimelineRefreshesStrictAirportProjectionWithoutARevocationOrExtraRead() = runTest {
        val cache = OfflineReadCache(MapSettings(), "traveller")
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val codec = ListSerializer(VisitTimelineEntryDto.serializer())
        var ownerCurrent = true
        val reader = UnvisitedTimelineReader(cache, this, sessionCurrent = { ownerCurrent })
        var reads = 0
        val gate = CompletableDeferred<Unit>()
        val stamp = cache.privateReadRevocations.value
        val firstAirport = io.tripventory.shared.api.AirportSnapshotEntryDto(
            geoEntityId = "airport-first", iataCode = "KRK", name = "First", lifecycleStatus = "ACTIVE",
            annualPassengers = 100_000, rarityTier = "RARE",
        )
        fun projection() = buildOverviewAirportProjection(listOf(firstAirport), setOf(firstAirport.geoEntityId),
            historyKnown = cache.load(key, codec) != null)
        val first = async { reader.readAutomatic(stamp, connected = { true }) {
            reads++
            gate.await()
            emptyList()
        } }
        runCurrent()
        val joined = async { reader.readAutomatic(stamp, connected = { true }) { error("Must join the held read") } }
        runCurrent()
        assertEquals(0L, reader.admittedRevision.value)
        assertTrue(projection().recordVisited.isEmpty(), "Unknown timeline cannot authorize all-time records")
        gate.complete(Unit)
        assertEquals(emptyList(), first.await()?.visible(cache, listOf(key)))
        assertEquals(emptyList(), joined.await()?.visible(cache, listOf(key)))
        assertEquals(1, reads)
        assertEquals(1L, reader.admittedRevision.value)
        assertEquals(stamp, cache.privateReadRevocations.value, "Ordinary hydration is not a denial or regrant")
        assertEquals(setOf(firstAirport.geoEntityId), projection().recordVisited)

        val lateGate = CompletableDeferred<Unit>()
        val stale = async { reader.readAutomatic(stamp, refreshExisting = true, connected = { true }) {
            lateGate.await()
            emptyList()
        } }
        runCurrent()
        ownerCurrent = false
        lateGate.complete(Unit)
        assertNull(stale.await())
        assertEquals(1L, reader.admittedRevision.value, "Retired owner cannot publish a hydration revision")
    }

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
        assertFalse(old.historyIncomplete)
        assertEquals(setOf(first.geoEntityId), old.recordVisited)
        val incomplete = buildOverviewAirportProjection(airports, setOf(first.geoEntityId), historyKnown = false)
        assertTrue(incomplete.historyIncomplete)
        assertNull(incomplete.rarest)
        assertTrue(incomplete.recordVisited.isEmpty())
        assertEquals(listOf(first), incomplete.sets.single().visited)
        val missing = buildOverviewAirportProjection(airports, emptySet(), historyKnown = false)
        assertTrue(missing.historyIncomplete)
        assertTrue(missing.sets.isEmpty())
        val empty = buildOverviewAirportProjection(airports, emptySet(), historyKnown = true)
        assertFalse(empty.historyIncomplete)
        assertNull(empty.rarest)
        assertTrue(empty.sets.isEmpty())

        // Combined airport data also depends on visits, not just flight history.
        val key = OfflineReadCache.KEY_VISIT_TIMELINE
        val denied = cache.beginPrivateRead(key)
        assertTrue(cache.resolvePrivateRead(key, denied, false, listOf(key)))
        val granted = cache.beginPrivateRead(key)
        assertFalse(cache.resolvePrivateRead(key, granted, true, listOf(key)))
        assertTrue(cache.grantVisitTimeline(granted, emptyList()))
        // No composition is required in between; the old projection is still invalid.
        assertNull(before.visible(cache, privateAirportHistoryKeys))

        val restored = requireNotNull(project(setOf(second.geoEntityId)).visible(cache, privateAirportHistoryKeys))
        assertEquals(second, restored.rarest)
        assertEquals(setOf(second.geoEntityId), restored.recordVisited)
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
        assertFalse(cache.resolvePrivateRead(key, granted, true, listOf(key)))
        assertTrue(cache.privateReadDenied(key))
        assertTrue(cache.grantTimedFlightHistory(granted, emptyList()))
        assertFalse(cache.privateReadDenied(key))
        // Even if Compose did not observe the intervening denial, its stamp changed.
        assertNull(old.visible(cache, privateFlightProjectionKeys))
        val fresh = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, listOf("SP-NEW", "KRK–CDG"))
        assertEquals(listOf("SP-NEW", "KRK–CDG"), fresh.visible(cache, privateFlightProjectionKeys))
        assertNull(fresh.visible(OfflineReadCache(settings, "other-account"), privateFlightProjectionKeys))
        cache.clearAll()
        assertNull(fresh.visible(cache, privateFlightProjectionKeys))
    }

    @Test
    fun worldmarkProjectionCannotReviveAfterCoalescedRecordDenialAndRegrant() = runTest {
        val scopes = io.tripventory.compose.wrapped.worldmarkPrivateScopes
        val cache = OfflineReadCache(MapSettings(), "worldmark-record")
        suspend fun check(scope: String, grant: suspend (Long) -> Boolean) {
            assertTrue(scope in scopes)
            val old = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, "old Worldmark")
            assertEquals("old Worldmark", old.visible(cache, scopes))
            assertTrue(cache.resolvePrivateRead(scope, cache.beginPrivateRead(scope), false, listOf(scope)))
            val attempt = cache.beginPrivateRead(scope)
            assertFalse(cache.resolvePrivateRead(scope, attempt, true, listOf(scope)))
            assertTrue(grant(attempt))
            assertNull(old.visible(cache, scopes), "coalesced grant must not revive the retained snapshot")
            val fresh = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, "new Worldmark")
            assertEquals("new Worldmark", fresh.visible(cache, scopes))
        }
        check(OfflineReadCache.KEY_TOP_SIGHTS) { cache.grantTopSights(it, emptyList()) }
        check(OfflineReadCache.KEY_ROAD_TRIPS) { cache.grantRoadTrips(it, emptyList()) }
        check(OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS) {
            cache.grantWrappedAchievements(it, io.tripventory.shared.api.AchievementsDto())
        }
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
