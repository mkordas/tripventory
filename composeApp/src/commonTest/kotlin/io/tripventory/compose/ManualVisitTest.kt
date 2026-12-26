package io.tripventory.compose

import io.tripventory.compose.autovisit.MapSettings
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.MutationSendResult
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineSyncEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class ManualVisitTest {
    private val request = CreateVisitRequestDto("city", "YEAR", "2025-01-01", "2025-12-31", "group")

    @Test
    fun visitsHaveTheirOwnDestinationAndExcludeAirports() {
        assertEquals(AppRoute.Explore("visits"), QuickCaptureTarget.CHECK_IN.route)
        assertTrue(allowsManualVisit("CITY"))
        assertTrue(allowsManualVisit("ATTRACTION"))
        assertTrue(allowsManualVisit("TERRITORIAL_UNIT"))
        assertFalse(allowsManualVisit("AIRPORT"))
        assertFalse(allowsManualVisit("TRANSPORT_HUB"))
    }

    @Test
    fun offlineVisitSurvivesReopeningAndRetriesTheSameMutationUntilOnline() = runTest {
        val settings = MapSettings()
        val outbox = OfflineOutbox(settings, "traveller")
        assertEquals(ManualVisitResult.Queued, saveManualVisit(request, outbox) { error("offline") })
        val reopened = OfflineOutbox(settings, "traveller")
        val pending = MutableStateFlow(reopened.pending())
        val queued = pending.value.single()
        assertTrue(queued.isPendingManualVisit())
        assertEquals(request, Json.decodeFromString<VisitCreateOfflinePayload>(queued.payloadJson).visit)
        assertTrue(OfflineOutbox(settings, "other").pending().isEmpty())
        val attempts = mutableListOf<String>()
        val engine = OfflineSyncEngine(reopened) {
            attempts += it.clientMutationId
            if (attempts.size == 1) MutationSendResult.RetryableFailure("offline") else MutationSendResult.Applied
        }
        backgroundScope.launch {
            retryManualVisits(pending) {
                engine.syncOnce()
                pending.value = reopened.pending()
            }
        }
        delay(16_000)
        assertEquals(listOf(queued.clientMutationId, queued.clientMutationId), attempts)
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun rejectedAndCancelledRequestsNeverEnterTheQueue() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "traveller")
        assertIs<ManualVisitResult.Rejected>(saveManualVisit(request, outbox) { throw ApiCallException(422, "invalid") })
        assertIs<ManualVisitResult.Rejected>(saveManualVisit(request, outbox) { throw kotlinx.serialization.SerializationException("bad payload") })
        assertIs<ManualVisitResult.Rejected>(saveManualVisit(request, outbox) { throw UnsupportedOperationException("unsupported") })
        assertFailsWith<CancellationException> {
            saveManualVisit(request, outbox) { throw CancellationException() }
        }
        assertTrue(outbox.pending().isEmpty())
    }

    @Test
    fun offlineFallbackExcludesDecodeAndUnsupportedErrors() {
        assertTrue(isOfflineFallbackError(Exception("offline")))
        assertTrue(isOfflineFallbackError(ApiCallException(503, "unavailable")))
        assertFalse(isOfflineFallbackError(ApiCallException(422, "invalid")))
        assertFalse(isOfflineFallbackError(kotlinx.serialization.SerializationException("bad payload")))
        assertFalse(isOfflineFallbackError(UnsupportedOperationException("unsupported")))
    }

    @Test
    fun localSearchSavesDirectlyWithoutWaitingForNetwork() = runTest {
        val outbox = OfflineOutbox(MapSettings(), "traveller")
        var attempted = false
        val result = saveManualVisit(request, outbox, queueOnly = true) {
            attempted = true
            error("unexpected network call")
        }
        assertFalse(attempted)
        assertEquals(ManualVisitResult.Queued, result)
        assertEquals(1, outbox.pending().size)
    }

    @Test
    fun storageFailureCannotBeMistakenForAQueuedVisit() = runTest {
        val full = object : com.russhwolf.settings.Settings by MapSettings() {
            override fun putString(key: String, value: String) = error("storage full")
        }
        val outbox = OfflineOutbox(full, "traveller")
        val result = saveManualVisit(request, outbox, queueOnly = true) { error("offline") }
        assertEquals(ManualVisitResult.StorageFailed, result)
        assertTrue(outbox.pending().isEmpty())
    }
}
