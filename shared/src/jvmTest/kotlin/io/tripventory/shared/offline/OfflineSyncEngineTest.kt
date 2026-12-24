package io.tripventory.shared.offline

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class OfflineSyncEngineTest {
    @Test
    fun `sync stops at the first conflict and preserves later mutations in FIFO`() = runBlocking {
        val first = mutation("123e4567-e89b-42d3-a456-426614174000", 1)
        val second = mutation("123e4567-e89b-42d3-a456-426614174001", 2)
        val third = mutation("123e4567-e89b-42d3-a456-426614174002", 3)
        val store = FakeStore(mutableListOf(first, second, third))
        val sent = mutableListOf<String>()
        val engine = OfflineSyncEngine(store, MutationTransport { mutation ->
            sent += mutation.clientMutationId
            if (mutation == first) MutationSendResult.Applied
            else MutationSendResult.Conflict("version conflict")
        })

        val result = engine.syncOnce()

        assertEquals(listOf(first.clientMutationId, second.clientMutationId), sent)
        assertEquals(1, result.applied)
        assertEquals(1, result.conflicts)
        assertEquals(2, result.remaining)
        assertEquals(MutationState.CONFLICT, store.items.first().state)
        assertEquals(third.clientMutationId, store.items.last().clientMutationId)
    }

    @Test
    fun `previously conflicted head blocks all later sends until explicit resolution`() = runBlocking {
        val conflicted = mutation("123e4567-e89b-42d3-a456-426614174010", 1).copy(state = MutationState.CONFLICT)
        val later = mutation("123e4567-e89b-42d3-a456-426614174011", 2)
        val store = FakeStore(mutableListOf(conflicted, later))
        var sendCount = 0
        val result = OfflineSyncEngine(store, MutationTransport {
            sendCount++
            MutationSendResult.Applied
        }).syncOnce()

        assertEquals(0, sendCount)
        assertEquals(0, result.applied)
        assertEquals(2, result.remaining)
    }

    @Test
    fun `only the explicitly saved manual flight can acknowledge a fresh actual outcome`() = runBlocking {
        val old = mutation("123e4567-e89b-42d3-a456-426614174020", 1).copy(mutationType = "FLIGHT_MANUAL_CREATE")
        val own = mutation("123e4567-e89b-42d3-a456-426614174021", 2).copy(mutationType = "FLIGHT_MANUAL_CREATE")
        val store = FakeStore(mutableListOf(old, own))
        val engine = OfflineSyncEngine(store, MutationTransport { MutationSendResult.AppliedNewActualManualFlight })
        val result = engine.syncOnce(own.clientMutationId)
        assertEquals(true, result.confirmedExplicitManualFlight)
        assertEquals(2, result.applied)
        assertEquals(false, engine.syncOnce(own.clientMutationId).confirmedExplicitManualFlight)

        val background = FakeStore(mutableListOf(own))
        assertEquals(false, OfflineSyncEngine(background, MutationTransport {
            MutationSendResult.AppliedNewActualManualFlight
        }).syncOnce().confirmedExplicitManualFlight)
        val duplicate = FakeStore(mutableListOf(own))
        assertEquals(false, OfflineSyncEngine(duplicate, MutationTransport {
            MutationSendResult.Applied
        }).syncOnce(own.clientMutationId).confirmedExplicitManualFlight)
    }

    @Test
    fun `discarded automatic receipt and explicit manual confirmation are counted independently`() = runBlocking {
        val automatic = mutation("123e4567-e89b-42d3-a456-426614174030", 1).copy(
            mutationType = "VISIT_CREATE",
            payloadJson = """{"visit":{"source":"GPS_AUTOMATIC"}}""",
        )
        val manual = mutation("123e4567-e89b-42d3-a456-426614174031", 2).copy(mutationType = "FLIGHT_MANUAL_CREATE")
        val store = FakeStore(mutableListOf(automatic, manual))
        val result = OfflineSyncEngine(store, MutationTransport {
            if (it.clientMutationId == automatic.clientMutationId) MutationSendResult.Discarded("consent revoked")
            else MutationSendResult.AppliedNewActualManualFlight
        }).syncOnce(manual.clientMutationId)
        assertEquals(1, result.discarded)
        assertEquals(1, result.applied)
        assertEquals(0, result.remaining)
        assertEquals(true, result.confirmedExplicitManualFlight)
    }

    private fun mutation(id: String, timestamp: Long) = PendingMutation(
        clientMutationId = id,
        mutationType = "ROAD_TRIP_TRACK_APPEND",
        payloadJson = "{\"roadTripTrackAppend\":{\"tripId\":\"trip\",\"points\":[]}}",
        createdAtEpochMillis = timestamp
    )

    private class FakeStore(val items: MutableList<PendingMutation>) : PendingMutationStore {
        override suspend fun pending(): List<PendingMutation> = items.toList()
        override suspend fun remove(clientMutationId: String) {
            items.removeAll { it.clientMutationId == clientMutationId }
        }
        override suspend fun markConflict(clientMutationId: String, message: String) {
            val index = items.indexOfFirst { it.clientMutationId == clientMutationId }
            if (index >= 0) items[index] = items[index].copy(state = MutationState.CONFLICT, conflictMessage = message)
        }
    }
}
