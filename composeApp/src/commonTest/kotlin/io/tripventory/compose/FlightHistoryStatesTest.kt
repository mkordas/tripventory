package io.tripventory.compose

import io.tripventory.compose.common.ScreenStateKind
import io.tripventory.compose.imports.canCommitImport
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
        assertEquals(ScreenStateKind.OFFLINE, flightHistoryStateKind(0, FlightHistoryAvailability.PARTIAL))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(1, FlightHistoryAvailability.PARTIAL))
        assertEquals(ScreenStateKind.ERROR, flightHistoryStateKind(0, FlightHistoryAvailability.UNAVAILABLE))
        assertEquals(ScreenStateKind.CONTENT, flightHistoryStateKind(1, FlightHistoryAvailability.UNAVAILABLE))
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
