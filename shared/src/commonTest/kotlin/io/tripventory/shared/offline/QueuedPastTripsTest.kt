package io.tripventory.shared.offline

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
    fun `list returns only new queued trips and survives unreadable items`() {
        val trip = QueuedPastTrips.payload(null, "2025-05-01", null, null, null, null, "CAR", stops)
        val edit = trip.copy(tripId = "existing")
        val pending = listOf(
            PendingMutation(id, "TRIP_HISTORICAL_UPSERT", QueuedPastTrips.encode(trip), null, 20),
            PendingMutation("123e4567-e89b-42d3-a456-426614174011", "TRIP_HISTORICAL_UPSERT", QueuedPastTrips.encode(edit), null, 10),
            PendingMutation("123e4567-e89b-42d3-a456-426614174012", "TRIP_HISTORICAL_UPSERT", "{\"broken\":1}", null, 5),
            PendingMutation("123e4567-e89b-42d3-a456-426614174013", "VISIT_CREATE", "{}", null, 1),
        )
        val listed = QueuedPastTrips.list(pending)
        assertEquals(listOf(id), listed.map { it.clientMutationId })
        assertEquals(listOf("paris", "lyon"), listed.single().trip.cityStops.map { it.geoEntityId })
        assertTrue(listed.single().trip.cityStops[1].transit)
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
}
