package io.tripventory.telemetry.application

import io.micrometer.core.instrument.MeterRegistry
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.telemetry.domain.FinalizedWeeklyFunnelReport
import io.tripventory.telemetry.domain.FunnelMaintenanceStatus
import io.tripventory.telemetry.domain.FunnelReportCell
import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import io.tripventory.telemetry.domain.FunnelVolumeRatio
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/** Fixed operational outcome categories only — never arbitrary strings or event names in metric labels. */
enum class FunnelIngestOutcome(val label: String) {
    ACCEPTED("accepted"),
    DISABLED("disabled"),
    INVALID_PAYLOAD("invalid_payload"),
    UNSOLICITED_CREDENTIALS("unsolicited_credentials"),
    PAYLOAD_TOO_LARGE("payload_too_large"),
    UNSUPPORTED_MEDIA("unsupported_media"),
    RATE_LIMITED("rate_limited"),
    UNAVAILABLE("unavailable"),
}

/**
 * Coordinates anonymous funnel ingestion, daily retention/closure maintenance, and k-suppressed finalized reporting.
 *
 * Operational metrics use ONLY fixed [FunnelIngestOutcome] labels — zero event names, zero user/request labels.
 */
@Service
class FunnelTelemetryService(
    private val properties: FunnelTelemetryProperties,
    private val repository: FunnelCounterRepository,
    private val metrics: MeterRegistry,
    private val clock: Clock,
) {
    // A recent checkpoint from a different process cannot authorize this instance after restart.
    @Volatile
    private var maintenanceSucceededLocally = false

    fun isEnabled(): Boolean = properties.enabled

    fun isShareEventApproved(): Boolean = properties.shareEventApproved

    fun isFounderEventApproved(): Boolean = properties.founderEventApproved

    fun isOperatorAccessEnabled(): Boolean = properties.operatorAccessEnabled

    fun recordOutcomeMetric(outcome: FunnelIngestOutcome) {
        metrics.counter(METRIC_INGEST_OUTCOME, "outcome", outcome.label).increment()
    }

    /**
     * Checks whether the retention maintenance SLA is healthy.
     * Fails closed when maintenance has previously failed or is stale beyond [FunnelTelemetryProperties.maintenanceStaleThreshold].
     */
    fun isRetentionSlaHealthy(): Boolean {
        if (!maintenanceSucceededLocally) return false
        val status = try {
            repository.loadMaintenanceStatus()
        } catch (_: Exception) {
            return false
        } ?: return false
        if (status.lastStatus != "OK") return false
        val lastOk = status.lastSuccessfulRunAt ?: return false
        val age = Duration.between(lastOk, clock.instant())
        return !age.isNegative && age <= properties.maintenanceStaleThreshold
    }

    /** Atomically increments the server-UTC-day aggregate counter for an already validated allowlisted [event]. */
    fun ingest(event: FunnelEvent): FunnelIngestOutcome {
        if (!properties.enabled) {
            recordOutcomeMetric(FunnelIngestOutcome.DISABLED)
            return FunnelIngestOutcome.DISABLED
        }
        if (!event.isAllowed(properties.shareEventApproved, properties.founderEventApproved)) {
            recordOutcomeMetric(FunnelIngestOutcome.INVALID_PAYLOAD)
            return FunnelIngestOutcome.INVALID_PAYLOAD
        }
        if (!isRetentionSlaHealthy()) {
            recordOutcomeMetric(FunnelIngestOutcome.UNAVAILABLE)
            return FunnelIngestOutcome.UNAVAILABLE
        }
        val todayUtc = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
        val minAllowedDay = todayUtc.minusDays((properties.dailyRetentionDays - 1).toLong())
        val result = try {
            repository.incrementDaily(event, todayUtc, minAllowedDay)
        } catch (_: Throwable) {
            recordOutcomeMetric(FunnelIngestOutcome.UNAVAILABLE)
            return FunnelIngestOutcome.UNAVAILABLE
        }
        return when (result) {
            FunnelIncrementResult.INCREMENTED -> {
                recordOutcomeMetric(FunnelIngestOutcome.ACCEPTED)
                FunnelIngestOutcome.ACCEPTED
            }
            FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED,
            FunnelIncrementResult.DROPPED_OVERFLOW -> {
                recordOutcomeMetric(FunnelIngestOutcome.UNAVAILABLE)
                FunnelIngestOutcome.UNAVAILABLE
            }
        }
    }

    fun recordMaintenanceFailureMetric() {
        metrics.counter(METRIC_MAINTENANCE_FAILURES).increment()
    }

    /** A collection kill switch must not prevent purge of previously retained counters. */
    fun maintenanceNeeded(): Boolean = properties.enabled || repository.hasRetainedData()

    /** Runs the transactional daily retention purge and completed ISO week closure. */
    @Synchronized
    fun runDailyMaintenance(): FunnelMaintenanceStatus {
        maintenanceSucceededLocally = false
        val now = clock.instant()
        val today = LocalDate.ofInstant(now, ZoneOffset.UTC)
        val status = try {
            repository.runDailyMaintenance(
                nowUtc = now,
                todayUtc = today,
                dailyRetentionDays = properties.dailyRetentionDays,
                weeklyRetentionMonths = properties.weeklyRetentionMonths,
            )
        } catch (ex: Throwable) {
            // The repository committed a fail-closed checkpoint before the purge.
            // Never overwrite a newer successful attempt from a different instance.
            metrics.counter(METRIC_MAINTENANCE_RUN, "status", "failed").increment()
            recordMaintenanceFailureMetric()
            throw ex
        }
        maintenanceSucceededLocally = status.lastStatus == "OK"
        metrics.counter(METRIC_MAINTENANCE_RUN, "status", status.lastStatus.lowercase()).increment()
        return status
    }

    /** Marks a finalized week as withheld if disclosure or abuse is suspected (never publishes a revised version). */
    fun withholdWeekForDisclosure(weekStart: LocalDate) {
        require(weekStart.dayOfWeek == DayOfWeek.MONDAY) { "weekStart must be an ISO Monday" }
        repository.withholdWeekForDisclosure(weekStart, clock.instant(), properties.weeklyRetentionMonths)
    }

    /**
     * Produces a fixed, disjoint, finalized ISO week report with k-suppression ([FunnelTelemetryProperties.minReportCountK]).
     *
     * Returns null if:
     * - retention SLA is breached (fail closed),
     * - [weekStart] is not an ISO Monday,
     * - [weekStart] is not a completed, finalized week within retention, or has been withheld.
     */
    fun getFinalizedWeeklyReport(weekStart: LocalDate): FinalizedWeeklyFunnelReport? {
        if (weekStart.dayOfWeek != DayOfWeek.MONDAY) return null
        if (!isRetentionSlaHealthy()) return null

        val todayUtc = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
        val currentWeekMonday = todayUtc.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        if (!weekStart.isBefore(currentWeekMonday)) return null

        val rawCounts = repository.loadFinalizedWeekCounts(
            weekStart = weekStart,
            todayUtc = todayUtc,
            weeklyRetentionMonths = properties.weeklyRetentionMonths,
        ) ?: return null

        val k = properties.minReportCountK
        val cells = FunnelEvent.entries.associateWith { event ->
            val value = rawCounts[event] ?: 0L
            if (value >= k) FunnelReportCell.Published(value) else FunnelReportCell.Withheld
        }

        val ratios = STANDARD_WEEKLY_RATIOS.map { (numeratorEvent, denominatorEvent) ->
            val numCell = cells[numeratorEvent]
            val denCell = cells[denominatorEvent]
            if (numCell is FunnelReportCell.Published && denCell is FunnelReportCell.Published && denCell.count > 0L) {
                // Ratios > 100% are valid event-volume ratios and must never be clamped.
                FunnelVolumeRatio.Published(
                    numeratorEvent = numeratorEvent,
                    denominatorEvent = denominatorEvent,
                    numerator = numCell.count,
                    denominator = denCell.count,
                    ratio = numCell.count.toDouble() / denCell.count.toDouble(),
                )
            } else {
                FunnelVolumeRatio.Withheld(numeratorEvent = numeratorEvent, denominatorEvent = denominatorEvent)
            }
        }

        return FinalizedWeeklyFunnelReport(
            weekStart = weekStart,
            weekEndExclusive = weekStart.plusDays(7),
            suppressionThresholdK = k,
            counts = cells,
            eventVolumeRatios = ratios,
        )
    }

    fun getMaintenanceStatus(): FunnelMaintenanceStatus? = repository.loadMaintenanceStatus()

    companion object {
        const val METRIC_INGEST_OUTCOME = "tripventory.telemetry.funnels.ingest"
        const val METRIC_MAINTENANCE_RUN = "tripventory.telemetry.funnels.maintenance"
        const val METRIC_MAINTENANCE_FAILURES = "tripventory.telemetry.funnels.maintenance.failures"

        private val STANDARD_WEEKLY_RATIOS: List<Pair<FunnelEvent, FunnelEvent>> = listOf(
            FunnelEvent.ONBOARDING_COMPLETED to FunnelEvent.ONBOARDING_SHOWN,
            FunnelEvent.IMPORT_PREVIEW_SHOWN to FunnelEvent.IMPORT_STARTED,
            FunnelEvent.IMPORT_COMMIT_SUCCEEDED to FunnelEvent.IMPORT_STARTED,
            FunnelEvent.IMPORT_COMMIT_ABANDONED to FunnelEvent.IMPORT_PREVIEW_SHOWN,
        )
    }
}
