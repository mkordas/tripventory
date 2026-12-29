package io.tripventory.compose

import io.tripventory.shared.api.TripUniqueContributionDto
import io.tripventory.shared.api.TripUniqueItemDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoadTripUniqueContributionTest {
    private class MemoryStorage : OfflineCacheStorage {
        val values = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = values[key]
        override fun putString(key: String, value: String) { values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }

    @Test
    fun `online unique credit cannot survive route account or authorization change`() = runTest {
        val cache = OfflineReadCache(MemoryStorage(), "same-account")
        val key = OfflineReadCache.KEY_ROAD_TRIPS
        val dto = TripUniqueContributionDto("trip", countries = listOf(TripUniqueItemDto("fr", "France", "s1", "Paris")))
        val projection = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, dto)
        fun visible(owner: OfflineReadCache = cache, id: String = "trip", route: Boolean = true, offline: Boolean = false) =
            visibleTripUniqueContribution(projection, owner, id, route, offline)
        assertEquals(dto, visible())
        assertNull(visible(id = "another-trip"))
        assertNull(visible(route = false))
        assertNull(visible(offline = true))
        assertNull(visible(OfflineReadCache(MemoryStorage(), "same-account")))
        assertTrue(cache.resolvePrivateRead(key, cache.beginPrivateRead(key), false, listOf(key)))
        assertNull(visible())
        assertTrue(cache.grantRoadTrips(cache.beginPrivateRead(key), emptyList()))
        assertNull(visible(), "A fresh grant cannot resurrect previous unique-credit evidence")
    }

    @Test
    fun `held unique credit cannot cross retired request or coalesced dependent denial and grant`() = runTest {
        val dto = TripUniqueContributionDto("trip", cities = listOf(TripUniqueItemDto("paris", "Paris", "s1", "Paris")))
        val cache = OfflineReadCache(MemoryStorage(), "same-account")
        // Exercise the same suspending read used by the composable, not just its display predicate.
        var request = Any()
        val previousRequest = request
        val oldReply = CompletableDeferred<TripUniqueContributionDto>()
        val retired = async(start = CoroutineStart.UNDISPATCHED) {
            readTripUniqueContribution(cache, "trip", { request === previousRequest }) { oldReply.await() }
        }
        request = Any() // same trip text, replaced API/cache/language/route request
        oldReply.complete(dto)
        assertNull(retired.await())
        val heldReply = CompletableDeferred<TripUniqueContributionDto>()
        val held = async(start = CoroutineStart.UNDISPATCHED) {
            readTripUniqueContribution(cache, "trip", { true }) { heldReply.await() }
        }
        val timeline = OfflineReadCache.KEY_VISIT_TIMELINE
        assertTrue(cache.resolvePrivateRead(timeline, cache.beginPrivateRead(timeline), false, listOf(timeline)))
        assertTrue(cache.grantVisitTimeline(cache.beginPrivateRead(timeline), emptyList()))
        heldReply.complete(dto)
        assertNull(held.await(), "A coalesced visit denial and regrant invalidates the previously authorized read")
        val fresh = readTripUniqueContribution(cache, "trip", { true }) { dto }?.getOrThrow()
        assertEquals(dto, visibleTripUniqueContribution(fresh, cache, "trip", true, false))
        val flights = OfflineReadCache.KEY_FLIGHTS
        assertTrue(cache.resolvePrivateRead(flights, cache.beginPrivateRead(flights), false, listOf(flights)))
        assertNull(visibleTripUniqueContribution(fresh, cache, "trip", true, false))
        var sent = false
        assertNull(readTripUniqueContribution(cache, "trip", { true }) { sent = true; dto })
        assertFalse(sent, "No unique-credit request should start under a known dependent refusal")
    }

    @Test
    fun `card stays hidden when the trip added nothing unique`() {
        val empty = TripUniqueContributionDto("trip")
        assertTrue(empty.countries.isEmpty() && empty.cities.isEmpty())
        val filled = TripUniqueContributionDto(
            tripId = "trip",
            countries = listOf(TripUniqueItemDto("fr", "France", "s1", "Paris")),
            cities = listOf(TripUniqueItemDto("paris", "Paris", "s1", "Paris")),
        )
        assertFalse(filled.countries.isEmpty() && filled.cities.isEmpty())
        assertEquals("Only this trip", UiStrings(UiLanguages.fromTag("en")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP))
        assertEquals("Tylko ta podróż", UiStrings(UiLanguages.fromTag("pl")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP))
        assertEquals("From Paris", UiStrings(UiLanguages.fromTag("en")).text(UiTextWorld.ROAD_ONLY_THIS_TRIP_FROM, "Paris"))
    }
}
