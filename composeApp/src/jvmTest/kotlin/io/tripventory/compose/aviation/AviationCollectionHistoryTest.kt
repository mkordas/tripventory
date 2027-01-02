package io.tripventory.compose.aviation

import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.compose.setBriefingHistoryDenied
import io.tripventory.compose.toSavedOption
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.FlightCandidateDto
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AviationCollectionHistoryTest {
    private class Store : OfflineCacheStorage {
        private val data = mutableMapOf<String, String>()
        override fun getStringOrNull(key: String) = data[key]
        override fun putString(key: String, value: String) { data[key] = value }
        override fun remove(key: String) { data.remove(key) }
    }
    private val timedSerializer = ListSerializer(FlightActivityDto.serializer())
    private val datedSerializer = ListSerializer(DateOnlyFlightDto.serializer())
    private val timedKey = OfflineReadCache.KEY_FLIGHTS
    private val datedKey = OfflineReadCache.KEY_DATE_ONLY_FLIGHTS
    private val pairKey = OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE

    private fun timed(version: Long = 1, registration: String = "SYNTH-TAIL") = FlightActivityDto(
        id = "shared-id", status = "COMPLETED", rowVersion = version,
        flight = FlightCandidateDto("synthetic", "flight", "LO123", "LO", "LO", "WAW", "JFK",
            FlightTimeDto("2026-07-01T10:00", "UTC", "Z", "2026-07-01T10:00:00Z"),
            FlightTimeDto("2026-07-01T18:00", "UTC", "Z", "2026-07-01T18:00:00Z"), "B788", "TEST"),
        createdAt = "2026-07-01T00:00:00Z", actualAircraftRegistration = registration,
    )
    private fun dated(version: Long = 2, status: String = "COMPLETED") = DateOnlyFlightDto(
        id = "shared-id", status = status, rowVersion = version, originIata = "WAW",
        destinationIata = "JFK", departureDate = "2026-07-01",
    )

    @Test
    fun `missing lane is unavailable but explicit empty lanes are a known empty collection`() {
        val cache = OfflineReadCache(Store(), "aviation-owner")
        assertNull(loadAviationFlightHistory(cache) { true })
        cache.save(timedKey, timedSerializer, listOf(timed()))
        assertNull(loadAviationFlightHistory(cache) { true })
        cache.save(datedKey, datedSerializer, emptyList())
        val both = assertNotNull(loadAviationFlightHistory(cache) { true })
        assertEquals(listOf(timed()), both.timed)
        assertTrue(both.dated.isEmpty())
        cache.save(timedKey, timedSerializer, emptyList())
        val empty = assertNotNull(loadAviationFlightHistory(cache) { true })
        assertTrue(empty.timed.isEmpty() && empty.dated.isEmpty())
        assertFalse(both.currentFor(cache) { true })
        assertEquals(AviationHistoryGate.INCOMPLETE, aviationHistoryGate(FlightHistoryAvailability.PARTIAL, true, false))
        assertEquals(AviationHistoryGate.LOADING, aviationHistoryGate(FlightHistoryAvailability.LOADING, true, false))
        assertEquals(AviationHistoryGate.ALLOWED, aviationHistoryGate(FlightHistoryAvailability.CACHED, true, false))
        assertEquals(AviationHistoryGate.DENIED, aviationHistoryGate(FlightHistoryAvailability.READY, true, true))
    }

    @Test
    fun `both readable cached lanes cannot override a legacy aggregate refusal`() = runTest {
        val cache = OfflineReadCache(Store(), "aviation-owner")
        cache.save(timedKey, timedSerializer, listOf(timed()))
        cache.save(datedKey, datedSerializer, emptyList())
        val previous = assertNotNull(loadAviationFlightHistory(cache) { true })
        setBriefingHistoryDenied(cache, true)
        assertNotNull(cache.load(timedKey, timedSerializer))
        assertNotNull(cache.load(datedKey, datedSerializer))
        assertFalse(cache.privateReadDenied(pairKey), "This is the legacy-only marker")
        assertNull(loadAviationFlightHistory(cache) { true })
        assertFalse(previous.currentFor(cache) { true })
        assertTrue(cache.resolvePrivateRead(pairKey, cache.beginPrivateRead(pairKey), false,
            listOf(OfflineReadCache.KEY_FLIGHT_BRIEFINGS)))
        assertNull(loadAviationFlightHistory(cache) { true })
    }

    @Test
    fun `authoritative row version decides before status or equipment is interpreted`() {
        val old = timed(1)
        val new = dated(2)
        val result = assertNotNull(authoritativeAviationRows(listOf(old), listOf(new)))
        assertTrue(result.timed.isEmpty(), "Superseded aircraft and tail must disappear")
        assertEquals(listOf(new), result.dated)
        assertFalse(result.identities().getValue(old.id).matches(old.toSavedOption()), "A stale timed route cannot display credited aircraft")
        assertTrue(result.identities().getValue(new.id).matches(new.toSavedOption()))
        val month = dated(3).copy(timePrecision = "MONTH", departureDate = null,
            departureSpanStart = "2026-07-01", departureSpanEnd = "2026-07-31")
        val monthIdentity = assertNotNull(authoritativeAviationRows(listOf(old), listOf(month))).identities().getValue(month.id)
        assertTrue(monthIdentity.matches(month.toSavedOption()))
        assertFalse(monthIdentity.matches(month.toSavedOption().copy(timePrecision = "YEAR")))
        assertFalse(monthIdentity.matches(month.toSavedOption().copy(timePrecision = "DATE_ONLY")))
        val cancelled = dated(3, "CANCELLED")
        assertEquals(listOf(cancelled), assertNotNull(authoritativeAviationRows(listOf(old), listOf(new, cancelled))).dated)
        assertEquals(listOf(timed(4)), assertNotNull(authoritativeAviationRows(listOf(timed(4), timed(4), old), listOf(new))).timed)
        assertNull(authoritativeAviationRows(listOf(timed(4), timed(4, "DIFFERENT")), emptyList()))
        assertNull(authoritativeAviationRows(listOf(timed(2)), listOf(dated(2))))
    }

    @Test
    fun `catalogue await cannot resurrect a revoked history or substitute an account`() = runTest {
        val cache = OfflineReadCache(Store(), "aviation-owner")
        val alternate = OfflineReadCache(Store(), "aviation-other")
        cache.save(timedKey, timedSerializer, listOf(timed()))
        cache.save(datedKey, datedSerializer, emptyList())
        var loginCurrent = true
        val before = assertNotNull(loadAviationFlightHistory(cache) { loginCurrent })
        assertFalse(before.currentFor(alternate) { true })
        val catalogue = CompletableDeferred<Unit>()
        val pending = async {
            catalogue.await()
            before.currentFor(cache) { loginCurrent }
        }
        runCurrent()
        val pairAttempt = cache.beginPrivateRead(pairKey)
        assertTrue(cache.resolvePrivateRead(pairKey, pairAttempt, false, listOf(OfflineReadCache.KEY_FLIGHT_BRIEFINGS)))
        assertNotNull(cache.load(timedKey, timedSerializer))
        assertNotNull(cache.load(datedKey, datedSerializer))
        catalogue.complete(Unit)
        assertFalse(pending.await())
        val recovery = cache.beginPrivateRead(pairKey)
        val timedAttempt = cache.beginPrivateRead(timedKey)
        val datedAttempt = cache.beginPrivateRead(datedKey)
        assertTrue(cache.grantTimedFlightHistory(timedAttempt, listOf(timed())))
        assertTrue(cache.grantDateOnlyFlightHistory(datedAttempt, emptyList()))
        assertTrue(cache.grantFlightBriefingHistory(recovery, timedAttempt, datedAttempt, listOf(timed()), emptyList()))
        setBriefingHistoryDenied(cache, false)
        val after = assertNotNull(loadAviationFlightHistory(cache) { loginCurrent })
        assertFalse(before.currentFor(cache) { loginCurrent }, "Same-row regrant cannot restamp old projection")
        loginCurrent = false
        assertFalse(after.currentFor(cache) { loginCurrent })
    }
}
