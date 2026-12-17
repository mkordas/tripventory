package io.tripventory.compose

import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.imports.canCommitImport
import io.tripventory.compose.imports.canCommitCurrentImport
import io.tripventory.compose.imports.IcsCommitAttempt
import io.tripventory.compose.imports.IcsPassengerApproval
import io.tripventory.shared.api.CsvImportPreviewDto
import io.tripventory.shared.api.CsvImportRowDto
import io.tripventory.shared.api.IcsCommitRequestDto
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FlightHistoryStatesTest {
    @Test
    fun `flight history state preserves loading empty content offline and failure precedence`() {
        assertEquals(ScreenStateKind.LOADING, flightHistoryStateKind(0, FlightHistoryAvailability.LOADING))
        assertEquals(ScreenStateKind.EMPTY, flightHistoryStateKind(0, FlightHistoryAvailability.READY))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(2, FlightHistoryAvailability.READY))
        assertEquals(ScreenStateKind.OFFLINE, flightHistoryStateKind(0, FlightHistoryAvailability.CACHED))
        assertEquals(ScreenStateKind.UNKNOWN, flightHistoryStateKind(0, FlightHistoryAvailability.PARTIAL))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(1, FlightHistoryAvailability.PARTIAL))
        assertEquals(ScreenStateKind.ERROR, flightHistoryStateKind(0, FlightHistoryAvailability.UNAVAILABLE))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(1, FlightHistoryAvailability.UNAVAILABLE))
    }

    @Test
    fun `partial cached and unavailable notices remain distinct even with content`() {
        assertEquals("flight.list.partial", flightHistoryNoticeKey(FlightHistoryAvailability.PARTIAL))
        assertEquals("flight.list.cached", flightHistoryNoticeKey(FlightHistoryAvailability.CACHED))
        assertEquals("flight.list.unavailable", flightHistoryNoticeKey(FlightHistoryAvailability.UNAVAILABLE))
        assertEquals(null, flightHistoryNoticeKey(FlightHistoryAvailability.READY))
        assertEquals(null, flightHistoryNoticeKey(FlightHistoryAvailability.LOADING))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(3, FlightHistoryAvailability.UNAVAILABLE))
    }

    private fun preview() = CsvImportPreviewDto(
        batchId = "batch-1",
        status = "REVIEWED",
        rows = listOf(CsvImportRowDto(2, "LO100", "READY")),
        requiresPassengerConfirmation = true,
        passengerConfirmed = true,
    )

    @Test
    fun `ics commit retry is rejected for stale batch revoked confirmation or edited passenger`() {
        val current = preview()
        val attempt = IcsCommitAttempt(current.batchId, IcsCommitRequestDto(true, "Passenger A"))
        assertTrue(attempt.canSubmit(current, false, true, " Passenger A "))
        assertFalse(attempt.canSubmit(null, false, true, "Passenger A"))
        assertFalse(attempt.canSubmit(current.copy(batchId = "batch-2"), false, true, "Passenger A"))
        assertFalse(attempt.canSubmit(current.copy(status = "COMMITTED"), false, true, "Passenger A"))
        assertFalse(attempt.canSubmit(current.copy(rows = emptyList()), false, true, "Passenger A"))
        assertFalse(attempt.canSubmit(current, true, true, "Passenger A"))
        assertFalse(attempt.canSubmit(current, false, false, "Passenger A"))
        assertFalse(attempt.canSubmit(current, false, true, "Passenger B"))
    }

    @Test
    fun `failed revoke and subsequent row review cannot reauthorize commit`() {
        val confirmed = preview().copy(passengerConfirmedName = "Passenger A")
        val attempt = IcsCommitAttempt(confirmed.batchId, IcsCommitRequestDto(true, "Passenger A"))
        val approved = IcsPassengerApproval.acknowledge(confirmed, confirmed.batchId, true, "Passenger A")
        assertTrue(attempt.canSubmit(confirmed, false, approved?.matches(confirmed, "Passenger A") == true, "Passenger A"))

        // Starting revocation drops the local acknowledgment, even if the request fails.
        val afterFailedRevoke = IcsPassengerApproval.acknowledge(confirmed, confirmed.batchId, false, "Passenger A")
        // Row review still returns the last confirmed name from the server.
        val reviewed = confirmed.copy(rows = listOf(CsvImportRowDto(3, "LO200", "READY")))
        assertFalse(attempt.canSubmit(reviewed, false, afterFailedRevoke?.matches(reviewed, "Passenger A") == true, "Passenger A"))
        val reconfirmed = IcsPassengerApproval.acknowledge(reviewed, reviewed.batchId, true, "Passenger A")
        assertTrue(attempt.canSubmit(reviewed, false, reconfirmed?.matches(reviewed, "Passenger A") == true, "Passenger A"))
        assertFalse(reconfirmed?.matches(reviewed, "Passenger B") == true)
        assertFalse(reconfirmed?.matches(reviewed.copy(batchId = "batch-2"), "Passenger A") == true)
    }

    @Test
    fun `failed commit sends identical original batch and request on retry`() = runTest {
        val current = preview()
        val attempt = IcsCommitAttempt(current.batchId, IcsCommitRequestDto(true, "Passenger A"))
        val requests = mutableListOf<Pair<String, IcsCommitRequestDto>>()
        suspend fun send(batchId: String, request: IcsCommitRequestDto): String {
            requests += batchId to request
            if (requests.size == 1) error("simulated transient failure")
            return "committed"
        }
        assertTrue(attempt.canSubmit(current, false, true, "Passenger A"))
        assertTrue(runCatching { attempt.send(::send) }.isFailure)
        assertTrue(attempt.canSubmit(current, false, true, "Passenger A"))
        assertEquals("committed", attempt.send(::send))
        assertEquals(List(2) { current.batchId to attempt.request }, requests)
    }

    @Test
    fun `csv commit requires a current uncommitted batch with ready rows`() {
        val current = preview().copy(requiresPassengerConfirmation = false)
        assertTrue(canCommitCurrentImport(current, false, current.batchId))
        assertFalse(canCommitCurrentImport(current, true, current.batchId))
        assertFalse(canCommitCurrentImport(current, false, "other"))
        assertFalse(canCommitCurrentImport(current.copy(status = "COMMITTED"), false, current.batchId))
        assertFalse(canCommitCurrentImport(current.copy(rows = emptyList()), false, current.batchId))
        assertFalse(canCommitCurrentImport(preview(), false, current.batchId))
    }

    @Test
    fun `ics import keeps the passenger gate before commit`() {
        assertFalse(
            canCommitImport(
                busy = false,
                readyRows = 1,
                status = "REVIEWED",
                requiresPassengerConfirmation = true,
                passengerConfirmed = false
            )
        )
        assertTrue(
            canCommitImport(
                busy = false,
                readyRows = 1,
                status = "REVIEWED",
                requiresPassengerConfirmation = true,
                passengerConfirmed = true
            )
        )
        assertTrue(
            canCommitImport(
                busy = false,
                readyRows = 1,
                status = "REVIEWED",
                requiresPassengerConfirmation = false,
                passengerConfirmed = false
            )
        )
        assertFalse(
            canCommitImport(
                busy = true,
                readyRows = 1,
                status = "REVIEWED",
                requiresPassengerConfirmation = false,
                passengerConfirmed = true
            )
        )
        assertFalse(
            canCommitImport(
                busy = false,
                readyRows = 0,
                status = "REVIEWED",
                requiresPassengerConfirmation = false,
                passengerConfirmed = true
            )
        )
        assertFalse(
            canCommitImport(
                busy = false,
                readyRows = 1,
                status = "COMMITTED",
                requiresPassengerConfirmation = false,
                passengerConfirmed = true
            )
        )
    }
}
