package io.tripventory.shared.offline

import io.tripventory.shared.api.HistoricalCityStopRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueuedPastTripsTest {
    private val id = "123e4567-e89b-42d3-a456-426614174010"
    private val stops = listOf(TripCityStopPayload("paris"), TripCityStopPayload("lyon", transit = true))

    @Test
    fun `payload never invents times and keeps the zone only with a typed time`() {
        val dateOnly = QueuedPastTrips.payload("  ", "2025-05-01", "", "", "", "Europe/Paris", "CAR", stops)
        assertNull(dateOnly.title); assertNull(dateOnly.endsOn); assertNull(dateOnly.startTime); assertNull(dateOnly.timeZoneId)
        val timed = QueuedPastTrips.payload("Alps", "2025-05-01", "2025-05-02", "08:30", "", "Europe/Paris", "TRAIN", stops)
        assertEquals("Europe/Paris", timed.timeZoneId); assertEquals("08:30", timed.startTime); assertNull(timed.endTime)
        assertEquals("Alps", timed.title)
    }

    @Test
    fun `list returns edits and creates in order and survives unreadable items`() {
        val trip = QueuedPastTrips.payload(null, "2025-05-01", null, null, null, null, "CAR", stops)
        val edit = trip.copy(tripId = "existing")
        val pending = listOf(
            PendingMutation(id, "TRIP_HISTORICAL_UPSERT", QueuedPastTrips.encode(trip), null, 20),
            PendingMutation("123e4567-e89b-42d3-a456-426614174011", "TRIP_HISTORICAL_UPSERT", QueuedPastTrips.encode(edit), null, 10),
            PendingMutation("123e4567-e89b-42d3-a456-426614174012", "TRIP_HISTORICAL_UPSERT", "{\"broken\":1}", null, 5),
            PendingMutation("123e4567-e89b-42d3-a456-426614174013", "VISIT_CREATE", "{}", null, 1),
        )
        val listed = QueuedPastTrips.list(pending)
        assertEquals(listOf("existing", null), listed.map { it.trip.tripId })
        assertEquals(id, listed.last().clientMutationId)
        assertEquals(listOf("paris", "lyon"), listed.last().trip.cityStops.map { it.geoEntityId })
        assertTrue(listed.last().trip.cityStops[1].transit)
    }

    @Test
    fun `autosave replaces the pending trip instead of queueing a second one`() = runTest {
        val outbox = OfflineOutbox(namespace = "queued-past-trips-test-${id.takeLast(6)}")
        try {
            val first = QueuedPastTrips.payload(null, "2025-05-01", null, null, null, null, "CAR", stops.take(1))
            outbox.upsertPending(id, QueuedPastTrips.MUTATION_TYPE, QueuedPastTrips.encode(first), 1)
            outbox.upsertPending(id, QueuedPastTrips.MUTATION_TYPE, QueuedPastTrips.encode(first.copy(cityStops = stops)), 2)
            val items = QueuedPastTrips.list(outbox.pending())
            assertEquals(1, items.size)
            assertEquals(2, items.single().trip.cityStops.size)
            outbox.markConflict(id, "overlap")
            assertFailsWith<IllegalArgumentException> {
                outbox.upsertPending(id, QueuedPastTrips.MUTATION_TYPE, QueuedPastTrips.encode(first), 3)
            }
        } finally {
            outbox.pending().forEach { outbox.remove(it.clientMutationId) }
        }
    }

    @Test
    fun `editable trip waits for close then retries the same complete update`() = runTest {
        val outbox = OfflineOutbox(namespace = "trip-draft-test")
        val draft = OfflineTripDraft(outbox)
        val request = HistoricalRoadTripRequestDto(
            title = "Route", startsOn = "2025-01-02", startTime = "10:00", timeZoneId = "Europe/Paris",
            notes = "Trip notes", expectedRowVersion = 4,
            cityStops = listOf(HistoricalCityStopRequestDto("city", note = "Stop", stopId = "stop", visitTargetId = "target"))
        )
        val sent = mutableListOf<PendingMutation>()
        val engine = OfflineSyncEngine(outbox) {
            sent += it
            if (sent.size == 1) MutationSendResult.RetryableFailure("offline") else MutationSendResult.Applied
        }
        try {
            val edit = QueuedPastTrips.fromRequest("trip", request)
            draft.save(edit, 1)
            assertEquals(0, engine.syncOnce().applied)
            assertTrue(sent.isEmpty())
            draft.save(edit.copy(title = "Final"), 2)
            draft.close()
            assertTrue(outbox.hasReadyTrip())
            assertEquals(1, engine.syncOnce().remaining)
            val queued = QueuedPastTrips.list(outbox.pending()).single().trip
            assertEquals("Final", queued.title)
            assertEquals("trip", queued.tripId)
            assertEquals(4L, queued.expectedRowVersion)
            assertEquals("Trip notes", queued.notes)
            assertEquals("Europe/Paris", queued.timeZoneId)
            assertEquals(TripCityStopPayload("city", note = "Stop", stopId = "stop", visitTargetId = "target"), queued.cityStops.single())
            assertEquals(1, engine.syncOnce().applied)
            assertEquals(sent.first(), sent.last())
            assertTrue(outbox.pending().isEmpty())
        } finally {
            draft.close()
            outbox.clear()
        }
    }

    @Test
    fun `timeline conflict blocks a draft until resolution wakes retry`() = runTest {
        val outbox = OfflineOutbox(namespace = "trip-conflict-test")
        val draft = OfflineTripDraft(outbox)
        try {
            val blocker = outbox.enqueue("VISIT_CREATE", "{}", 1)
            outbox.markConflict(blocker.clientMutationId, "overlap")
            draft.save(TripHistoricalUpsertPayload(title = "Next"), 2)
            draft.close()
            val revision = outbox.tripRevisions.value
            assertEquals(false, outbox.hasReadyTrip())
            outbox.resolveConflict(blocker.clientMutationId, "{}", null)
            assertTrue(outbox.tripRevisions.value > revision)
            assertTrue(outbox.hasReadyTrip())
            outbox.markConflict(draft.id, "stale")
            assertEquals(false, outbox.hasReadyTrip())
            assertEquals("stale", QueuedPastTrips.list(outbox.pending()).single().conflictMessage)
        } finally {
            draft.close()
            outbox.clear()
        }
    }

    @Test
    fun `send claim never acknowledges a stale trip snapshot after a newer autosave`() = runTest {
        val outbox = OfflineOutbox(namespace = "trip-stale-claim-test")
        val draft = OfflineTripDraft(outbox)
        val sent = mutableListOf<PendingMutation>()
        val initial = TripHistoricalUpsertPayload(title = "Earlier")
        val latest = initial.copy(title = "Latest")
        try {
            draft.save(initial, 1)
            var interpose = true
            val store = object : PendingMutationStore by outbox {
                override suspend fun pendingById(clientMutationId: String): PendingMutation? {
                    val stale = outbox.pendingById(clientMutationId)
                    if (interpose && clientMutationId == draft.id) {
                        // Deterministically place an autosave and editor close between the old
                        // snapshot read and the actual process-wide send claim.
                        interpose = false
                        draft.save(latest, 2)
                        draft.close()
                    }
                    return stale
                }
            }
            val engine = OfflineSyncEngine(store) { mutation ->
                sent += mutation
                // A sender owns this immutable payload until its acknowledgement completes.
                assertFailsWith<IllegalArgumentException> {
                    outbox.upsertPending(draft.id, QueuedPastTrips.MUTATION_TYPE,
                        QueuedPastTrips.encode(initial), 3)
                }
                assertEquals(mutation, outbox.pendingById(draft.id))
                MutationSendResult.Applied
            }
            assertEquals(1, engine.syncOnce().remaining)
            assertTrue(sent.isEmpty(), "an earlier snapshot must not be sent or acknowledged")
            assertEquals(latest, QueuedPastTrips.list(outbox.pending()).single().trip)
            assertEquals(1, engine.syncOnce().applied)
            assertEquals(listOf(QueuedPastTrips.encode(latest)), sent.map { it.payloadJson })
            assertTrue(outbox.pending().isEmpty())
        } finally {
            draft.close()
            outbox.clear()
        }
    }

}
