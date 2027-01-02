package io.tripventory.compose.briefing

import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.shared.domain.briefing.FlightContext
import kotlinx.datetime.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BriefingAlertSchedulerTest {
    private val now = Instant.parse("2027-01-01T08:00:00Z")
    private val flight = FlightContext(
        segmentId = "seg-mxp-alc",
        originIata = "MXP",
        destinationIata = "ALC",
        originCountryIso = "IT",
        destinationCountryIso = "ES",
        operatingAirline = "U2",
        scheduledDepartureUtc = Instant.parse("2027-01-01T14:00:00Z"),
        departureTerminal = "t1",
    )

    @Test
    fun schedules4hPreflightAlertWithWorstCaseTransferTime() {
        val transfers = listOf(
            TerminalTransferDto("t2", "t1", "PRE_CHECKIN", minMinutes = 8, maxMinutes = 12, status = "ACTIVE"),
            TerminalTransferDto("t3", "t1", "PRE_CHECKIN", minMinutes = 15, maxMinutes = 25, status = "ACTIVE"),
        )
        val plan = BriefingAlertScheduler.buildPlan(
            flight = flight,
            previousTerminal = null,
            activeTerminals = listOf("t1", "t2", "t3"),
            transfers = transfers,
            prefs = FlightTerminalAlertPrefDto(enabled = true, leadMinutesBeforeDeparture = 240),
            nowUtc = now,
        )
        assertEquals(1, plan.size)
        val alert = plan.single()
        assertEquals("TERMINAL_PREFLIGHT", alert.kind)
        assertEquals(Instant.parse("2027-01-01T10:00:00Z"), alert.fireAtUtc)
        assertTrue(alert.body.contains("25 min"))
    }

    @Test
    fun terminalSwitchReplacesOldAlertImmediatelyAndCancelledOrPendingReturnsEmpty() {
        val plan = BriefingAlertScheduler.buildPlan(
            flight = flight.copy(departureTerminal = "t2"),
            previousTerminal = "t1",
            activeTerminals = listOf("t1", "t2"),
            transfers = emptyList(),
            prefs = FlightTerminalAlertPrefDto(enabled = true),
            nowUtc = now,
        )
        val change = plan.first { it.kind == "TERMINAL_CHANGE" }
        assertEquals(now, change.fireAtUtc)
        assertEquals("tv-alert:seg-mxp-alc:terminal", change.replacesKey)
        assertTrue(change.title.contains("T1 → T2"))

        assertTrue(
            BriefingAlertScheduler.buildPlan(flight.copy(isCancelled = true), "t1", listOf("t1"), emptyList(), FlightTerminalAlertPrefDto(), now).isEmpty()
        )
        assertTrue(
            BriefingAlertScheduler.buildPlan(flight.copy(pendingCorrection = true), "t1", listOf("t1"), emptyList(), FlightTerminalAlertPrefDto(), now).isEmpty()
        )
        assertTrue(
            BriefingAlertScheduler.buildPlan(flight, null, listOf("t1"), emptyList(), FlightTerminalAlertPrefDto(enabled = false), now).isEmpty()
        )
    }
}
