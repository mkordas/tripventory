package io.tripventory.compose.briefing

import io.tripventory.shared.api.FlightTerminalAlertPrefDto
import io.tripventory.shared.api.TerminalTransferDto
import io.tripventory.shared.domain.briefing.FlightContext
import io.tripventory.shared.domain.briefing.TerminalTransferResolver
import kotlinx.datetime.Instant

/**
 * Pure cross-platform notification plan for pre-flight terminal alerts and "Leave for gate" reminders.
 * Never includes private lounge cards or secrets in notification payloads.
 * Platform bridges (Android WorkManager/AlarmManager, iOS UNUserNotificationCenter, Web Notification API)
 * consume this deterministic list to schedule/replace/cancel alerts atomically.
 */
data class ScheduledBriefingNotification(
    /** Deduplication key: one active notification per (segmentId, kind). */
    val notificationKey: String,
    val segmentId: String,
    val kind: String, // TERMINAL_PREFLIGHT | TERMINAL_CHANGE | LEAVE_FOR_GATE
    val fireAtUtc: Instant,
    val title: String,
    val body: String,
    val deepLinkRoute: String,
    val replacesKey: String? = null,
)

object BriefingAlertScheduler {
    fun buildPlan(
        flight: FlightContext,
        previousTerminal: String?,
        activeTerminals: List<String>,
        transfers: List<TerminalTransferDto>,
        prefs: FlightTerminalAlertPrefDto,
        nowUtc: Instant,
    ): List<ScheduledBriefingNotification> {
        if (!prefs.enabled || flight.isCancelled || flight.isDeleted || flight.pendingCorrection) {
            return emptyList()
        }
        val effectiveUtc = flight.estimatedDepartureUtc ?: flight.scheduledDepartureUtc
        val alerts = mutableListOf<ScheduledBriefingNotification>()
        val targetTerminal = flight.departureTerminal

        // Immediate terminal change alert replacing any previous preflight terminal notification.
        if (!previousTerminal.isNullOrBlank() && !targetTerminal.isNullOrBlank() &&
            !previousTerminal.equals(targetTerminal, ignoreCase = true)
        ) {
            alerts.add(
                ScheduledBriefingNotification(
                    notificationKey = "tv-alert:${flight.segmentId}:terminal-change",
                    segmentId = flight.segmentId,
                    kind = "TERMINAL_CHANGE",
                    fireAtUtc = nowUtc,
                    title = "Terminal change ${previousTerminal.uppercase()} → ${targetTerminal.uppercase()}",
                    body = "Head to ${targetTerminal.uppercase()} for ${flight.originIata} → ${flight.destinationIata}.",
                    deepLinkRoute = "flight/${flight.segmentId}/briefing",
                    replacesKey = "tv-alert:${flight.segmentId}:terminal",
                )
            )
        }

        // Standard pre-flight terminal alert (default 4h before scheduled/estimated departure).
        val leadMs = prefs.leadMinutesBeforeDeparture * 60_000L
        val preflightAt = Instant.fromEpochMilliseconds(effectiveUtc.toEpochMilliseconds() - leadMs)
        if (preflightAt > nowUtc) {
            val body = if (targetTerminal.isNullOrBlank()) {
                "Check your departure terminal for ${flight.originIata} → ${flight.destinationIata}."
            } else {
                val transfer = TerminalTransferResolver.computeToTarget(transfers, activeTerminals, targetTerminal)
                when {
                    activeTerminals.size <= 1 -> "Head to ${targetTerminal.uppercase()}."
                    transfer.unavailableOrigins.isNotEmpty() ->
                        "Head to ${targetTerminal.uppercase()}. Transfer unavailable from ${transfer.unavailableOrigins.joinToString(", ") { it.uppercase() }}. Allow security time."
                    transfer.maxOtherTerminalMinutes != null ->
                        "Head to ${targetTerminal.uppercase()}. Reaching ${targetTerminal.uppercase()} from another terminal can take up to ${transfer.maxOtherTerminalMinutes} min. Allow security time."
                    else -> "Head to ${targetTerminal.uppercase()}. Allow transfer and security time."
                }
            }
            alerts.add(
                ScheduledBriefingNotification(
                    notificationKey = "tv-alert:${flight.segmentId}:terminal",
                    segmentId = flight.segmentId,
                    kind = "TERMINAL_PREFLIGHT",
                    fireAtUtc = preflightAt,
                    title = if (targetTerminal.isNullOrBlank()) "Check terminal · ${flight.originIata}" else "Head to ${targetTerminal.uppercase()} · ${flight.originIata}",
                    body = body,
                    deepLinkRoute = "flight/${flight.segmentId}/briefing",
                )
            )
        }
        return alerts
    }
}
