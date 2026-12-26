package io.tripventory.telemetry.application

import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.telemetry.domain.FunnelMaintenanceStatus
import io.tripventory.telemetry.domain.SealedWeekStatus
import java.time.Instant
import java.time.LocalDate

/** Result of an atomic daily counter increment. */
enum class FunnelIncrementResult {
    INCREMENTED,
    DROPPED_SEALED_OR_EXPIRED,
    DROPPED_OVERFLOW,
}

/** Persistence port for bounded anonymous aggregate funnel counters and maintenance checkpoints. */
interface FunnelCounterRepository {
    /**
     * Atomically increments the DAY counter for [receiptUtcDate] and [event].
     * Returns [FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED] if the date falls in a sealed week or before retention.
     * Overflow-safe: saturates/drops cleanly if `Long.MAX_VALUE` would overflow.
     */
    fun incrementDaily(event: FunnelEvent, receiptUtcDate: LocalDate, minAllowedDay: LocalDate): FunnelIncrementResult

    /** Runs daily retention purge and ISO week closure under a single transactional DB lock across instances. */
    fun runDailyMaintenance(
        nowUtc: Instant,
        todayUtc: LocalDate,
        dailyRetentionDays: Int,
        weeklyRetentionMonths: Long,
    ): FunnelMaintenanceStatus

    /** Persist the failed attempt independently of the rolled-back purge, preserving the last success. */
    fun recordMaintenanceFailure(nowUtc: Instant)

    /** Marks a published or pending ISO week as withheld on suspected disclosure or abuse (no replacement revision). */
    fun withholdWeekForDisclosure(weekStart: LocalDate, nowUtc: Instant)

    /** Reads finalized weekly counts for a single completed, non-expired ISO week, or null if unavailable/withheld/expired. */
    fun loadFinalizedWeekCounts(weekStart: LocalDate, todayUtc: LocalDate, weeklyRetentionMonths: Long): Map<FunnelEvent, Long>?

    /** True when prior counters or retention metadata need maintenance even with collection disabled. */
    fun hasRetainedData(): Boolean

    /** Reads the fixed operational maintenance checkpoint (no event data). */
    fun loadMaintenanceStatus(): FunnelMaintenanceStatus?

    /** Returns the seal status for a specific ISO Monday, or null if not yet sealed. */
    fun loadSealedWeekStatus(weekStart: LocalDate): SealedWeekStatus?
}
