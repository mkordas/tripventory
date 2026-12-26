package io.tripventory.compose

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OfflineSyncEngine
import io.tripventory.shared.offline.OfflineTripDraft
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.QueuedPastTrips
import io.tripventory.shared.offline.TripHistoricalUpsertPayload
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.builtins.ListSerializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class OfflineRoadTripsTest {
    @Test
    fun `prefetch keeps newer screen data on late or failed load and partitions accounts`() = runTest {
        val storage = object : OfflineCacheStorage {
            val values = mutableMapOf<String, String>()
            override fun getStringOrNull(key: String) = values[key]
            override fun putString(key: String, value: String) { values[key] = value }
            override fun remove(key: String) { values.remove(key) }
        }
        val status = OfflineCopyStatus()
        val cache = OfflineReadCache(storage, "account-a", status::record)
        val serializer = ListSerializer(RoadTripDto.serializer())
        val key = OfflineReadCache.KEY_ROAD_TRIPS
        val trip = RoadTripDto("trip", "activity", "First", "HISTORICAL_CITIES", "COMPLETED", rowVersion = 0, createdAt = "2025-01-02")
        refreshOfflineRoadTrips(cache, status) { listOf(trip) }
        assertEquals(listOf(trip), cache.load(key, serializer))
        assertNull(OfflineReadCache(storage, "account-b").load(key, serializer))
        val latest = listOf(trip.copy(title = "Latest", rowVersion = 1))
        refreshOfflineRoadTrips(cache, status) {
            cache.save(key, serializer, latest)
            listOf(trip)
        }
        refreshOfflineRoadTrips(cache, status) { error("Offline") }
        assertEquals(latest, OfflineReadCache(storage, "account-a").load(key, serializer))
        refreshOfflineRoadTrips(cache, status) { emptyList() }
        assertEquals(emptyList(), cache.load(key, serializer))
    }

    @Test
    fun `reconnect retries a released draft without resending the live form`() = runTest {
        val outbox = OfflineOutbox(namespace = "road-retry-test")
        val draft = OfflineTripDraft(outbox)
        val done = CompletableDeferred<Unit>()
        var attempts = 0
        val engine = OfflineSyncEngine(outbox) {
            attempts++
            if (attempts == 1) MutationSendResult.RetryableFailure("offline") else MutationSendResult.Applied
        }
        try {
            draft.save(TripHistoricalUpsertPayload(title = "Draft"), 1)
            backgroundScope.launch {
                retryOfflineTrips(outbox, {}) {
                    if (engine.syncOnce().applied == 1) done.complete(Unit)
                }
            }
            kotlinx.coroutines.yield()
            assertEquals(0, attempts)
            draft.close()
            done.await()
            assertEquals(2, attempts)
            assertTrue(outbox.pending().isEmpty())
        } finally {
            draft.close()
            outbox.clear()
        }
    }

    @Test
    fun `rate limits and timeouts retry while stale versions require review`() = runTest {
        val mutation = PendingMutation(
            "123e4567-e89b-42d3-a456-426614174010", QueuedPastTrips.MUTATION_TYPE,
            QueuedPastTrips.encode(TripHistoricalUpsertPayload(tripId = "trip", expectedRowVersion = 1)), null, 1
        )
        suspend fun send(status: HttpStatusCode): MutationSendResult {
            val http = HttpClient(MockEngine { respond("{}", status) }) {
                expectSuccess = true
                install(ContentNegotiation) { json() }
            }
            return try {
                KtorOfflineMutationTransport(http, "https://api.example.test").send(mutation)
            } finally {
                http.close()
            }
        }
        assertIs<MutationSendResult.RetryableFailure>(send(HttpStatusCode.RequestTimeout))
        assertIs<MutationSendResult.RetryableFailure>(send(HttpStatusCode.TooManyRequests))
        assertIs<MutationSendResult.Conflict>(send(HttpStatusCode.Conflict))
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `new trip revision wakes backoff sleep immediately`() = runTest {
        val outbox = OfflineOutbox(namespace = "road-backoff-wake-test")
        val first = OfflineTripDraft(outbox)
        val second = OfflineTripDraft(outbox)
        var refreshes = 0
        var attempts = 0
        val engine = OfflineSyncEngine(outbox) {
            attempts++
            if (attempts == 1) MutationSendResult.RetryableFailure("offline") else MutationSendResult.Applied
        }
        try {
            backgroundScope.launch {
                retryOfflineTrips(outbox, { refreshes++ }) {
                    engine.syncOnce()
                }
            }
            kotlinx.coroutines.test.runCurrent()
            first.save(TripHistoricalUpsertPayload(title = "First"), 1)
            first.close()
            kotlinx.coroutines.test.runCurrent()
            assertEquals(1, refreshes)
            assertEquals(1, attempts)
            kotlinx.coroutines.test.advanceTimeBy(1_000L)
            kotlinx.coroutines.test.runCurrent()
            assertEquals(1, attempts)
            second.save(TripHistoricalUpsertPayload(title = "Second"), 2)
            second.close()
            kotlinx.coroutines.test.runCurrent()
            assertEquals(2, refreshes)
            assertEquals(3, attempts)
            assertTrue(outbox.pending().isEmpty())
        } finally {
            first.close()
            second.close()
            outbox.clear()
        }
    }
}
