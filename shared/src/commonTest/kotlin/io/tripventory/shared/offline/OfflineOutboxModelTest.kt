package io.tripventory.shared.offline

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.Json

class OfflineOutboxModelTest {
    @Test
    fun `only supported offline mutations and stable UUIDs are accepted`() {
        val valid = PendingMutation(
            "123e4567-e89b-42d3-a456-426614174000", "FLIGHT_MANUAL_CORRECTION",
            "{\"flightId\":\"id\"}", 4, 1_767_000_000_000
        )
        assertEquals(4, valid.baseVersion)
        val roadTripPoint = PendingMutation(
            "123e4567-e89b-42d3-a456-426614174001", "ROAD_TRIP_TRACK_APPEND",
            "{\"tripId\":\"trip-id\",\"points\":[]}", null, 1_767_000_000_001
        )
        assertEquals("ROAD_TRIP_TRACK_APPEND", roadTripPoint.mutationType)
        assertFailsWith<IllegalArgumentException> {
            PendingMutation("not-a-uuid", "FLIGHT_MANUAL_CORRECTION", "{}", null, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            PendingMutation("123e4567-e89b-42d3-a456-426614174000", "UNKNOWN", "{}", null, 0)
        }
    }

    @Test
    fun `offline queue rejects writes instead of silently exceeding its storage budget`() {
        requirePendingQueueCapacity(9_999, 10_000)
        assertFailsWith<IllegalArgumentException> { requirePendingQueueCapacity(10_000, 10_000) }
    }

    @Test
    fun `offline outbox storage is isolated by authenticated account namespace`() {
        val firstAccount = OfflineOutbox(namespace = "google-subject-a")
        val secondAccount = OfflineOutbox(namespace = "google-subject-b")
        val localDemo = OfflineOutbox(namespace = "local")
        assertEquals(false, firstAccount.storageKey == secondAccount.storageKey)
        assertEquals(false, firstAccount.storageKey == localDemo.storageKey)
        assertFailsWith<IllegalArgumentException> { OfflineOutbox(namespace = "") }
    }

    @Test
    fun `corrupt persisted queue fails closed instead of decoding as empty`() {
        val error = assertFailsWith<IllegalStateException> {
            decodePendingMutations("not valid json", Json)
        }
        kotlin.test.assertTrue(error.message.orEmpty().contains("left untouched"))
    }
}
