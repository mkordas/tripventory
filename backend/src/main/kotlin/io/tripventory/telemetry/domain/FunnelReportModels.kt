package io.tripventory.telemetry.domain

import io.tripventory.shared.telemetry.FunnelEvent
import java.time.Instant
import java.time.LocalDate

/** Cell value in a finalized weekly funnel report. Absent, zero, and below-k counts are all identically [Withheld]. */
sealed interface FunnelReportCell {
    data class Published(val count: Long) : FunnelReportCell
    data object Withheld : FunnelReportCell
}

/**
 * Same-week event-volume ratio (never user conversion or cohort retention).
 * Ratios above 100% (> 1.0) are preserved honestly and never clamped.
 */
sealed interface FunnelVolumeRatio {
    data class Published(
        val numeratorEvent: FunnelEvent,
        val denominatorEvent: FunnelEvent,
        val numerator: Long,
        val denominator: Long,
        val ratio: Double,
    ) : FunnelVolumeRatio

    data class Withheld(
        val numeratorEvent: FunnelEvent,
        val denominatorEvent: FunnelEvent,
    ) : FunnelVolumeRatio
}

/** Fixed, disjoint, finalized ISO week report (no daily cells, no overlapping windows, no exact suppressed totals). */
data class FinalizedWeeklyFunnelReport(
    val weekStart: LocalDate,
    val weekEndExclusive: LocalDate,
    val suppressionThresholdK: Long,
    val counts: Map<FunnelEvent, FunnelReportCell>,
    val eventVolumeRatios: List<FunnelVolumeRatio>,
)

/** Operational status of the daily funnel maintenance job (fixed operational metadata only; zero event payloads). */
data class FunnelMaintenanceStatus(
    val lastSuccessfulRunAt: Instant?,
    val lastAttemptedRunAt: Instant?,
    val lastStatus: String,
    val lastPurgedBeforeDay: LocalDate?,
    val lastPurgedBeforeWeek: LocalDate?,
)

enum class SealedWeekStatus {
    FINALIZED,
    INCOMPLETE_WITHHELD,
    DISCLOSURE_WITHHELD,
}
