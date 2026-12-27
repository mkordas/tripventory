package io.tripventory.telemetry.infrastructure.jdbc

import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.telemetry.application.FunnelCounterRepository
import io.tripventory.telemetry.application.FunnelIncrementResult
import io.tripventory.telemetry.domain.FunnelMaintenanceStatus
import io.tripventory.telemetry.domain.SealedWeekStatus
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.transaction.annotation.Transactional
import java.sql.Date
import java.sql.Timestamp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters

/**
 * PostgreSQL/JDBC implementation for `funnel_counter`, `funnel_sealed_week`, and `funnel_maintenance_state`.
 *
 * Uses transaction-scoped advisory locks (`pg_advisory_xact_lock`) so concurrent ingest and daily closure/purge
 * across multiple instances cannot race a late daily increment into a sealed ISO week.
 */
@Repository
class JdbcFunnelCounterRepository(
    private val jdbc: JdbcTemplate,
    transactionManager: PlatformTransactionManager,
) : FunnelCounterRepository {
    private val maintenanceTransaction = TransactionTemplate(transactionManager).apply {
        propagationBehavior = TransactionDefinition.PROPAGATION_REQUIRES_NEW
    }

    @Transactional
    override fun incrementDaily(
        event: FunnelEvent,
        receiptUtcDate: LocalDate,
        minAllowedDay: LocalDate,
    ): FunnelIncrementResult {
        if (receiptUtcDate.isBefore(minAllowedDay)) {
            return FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED
        }
        val retainedFrom = maintenanceAccessStatus()?.lastPurgedBeforeDay
        if (retainedFrom == null || receiptUtcDate.isBefore(retainedFrom)) {
            return FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED
        }
        val weekMonday = receiptUtcDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        // Shared lock with maintenance on this week so closure cannot seal the week mid-increment.
        jdbc.query("SELECT pg_advisory_xact_lock_shared(?)", { _, _ -> Unit }, weekLockKey(weekMonday))

        val sealed = jdbc.query(
            "SELECT 1 FROM funnel_sealed_week WHERE week_start = ?",
            { _, _ -> true },
            Date.valueOf(weekMonday),
        ).isNotEmpty()
        if (sealed) {
            return FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED
        }

        val updated = jdbc.update(
            """
            INSERT INTO funnel_counter (period_type, period_start, event, count)
            VALUES ('DAY', ?, ?, 1)
            ON CONFLICT (period_type, period_start, event)
            DO UPDATE SET count = funnel_counter.count + 1
            WHERE funnel_counter.count < 9223372036854775807
            """.trimIndent(),
            Date.valueOf(receiptUtcDate),
            event.wireName,
        )
        return if (updated > 0) FunnelIncrementResult.INCREMENTED else FunnelIncrementResult.DROPPED_OVERFLOW
    }

    override fun runDailyMaintenance(
        nowUtc: Instant,
        todayUtc: LocalDate,
        dailyRetentionDays: Int,
        weeklyRetentionMonths: Long,
    ): FunnelMaintenanceStatus {
        val attempt = beginMaintenanceAttempt(nowUtc)
        return completeMaintenanceAttempt(attempt, nowUtc, todayUtc, dailyRetentionDays, weeklyRetentionMonths)
    }

    /**
     * Commit a pessimistic FAILED marker before any work that may roll back. The timestamp is
     * an exact database-generated attempt version: even simultaneous fixed clocks get distinct
     * versions. The last successful purge and its retained boundaries are preserved.
     */
    internal fun beginMaintenanceAttempt(nowUtc: Instant): Instant = checkNotNull(maintenanceTransaction.execute {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", { _, _ -> Unit }, MAINTENANCE_LOCK_KEY)
        jdbc.queryForObject(
            """
            INSERT INTO funnel_maintenance_state (job_name, last_attempted_run_at, last_status)
            VALUES (?, ?, 'FAILED')
            ON CONFLICT (job_name) DO UPDATE SET
                last_attempted_run_at = GREATEST(
                    EXCLUDED.last_attempted_run_at,
                    funnel_maintenance_state.last_attempted_run_at + INTERVAL '1 microsecond'
                ),
                last_status = 'FAILED'
            RETURNING last_attempted_run_at
            """.trimIndent(),
            { rs, _ -> rs.getTimestamp("last_attempted_run_at").toInstant() },
            JOB_NAME,
            Timestamp.from(nowUtc),
        )
    })

    internal fun completeMaintenanceAttempt(
        attempt: Instant,
        nowUtc: Instant,
        todayUtc: LocalDate,
        dailyRetentionDays: Int,
        weeklyRetentionMonths: Long,
    ): FunnelMaintenanceStatus = checkNotNull(maintenanceTransaction.execute {
        // A superseded or interrupted attempt cannot reopen access or advance stale boundaries.
        jdbc.query("SELECT pg_advisory_xact_lock(?)", { _, _ -> Unit }, MAINTENANCE_LOCK_KEY)
        val current = checkNotNull(loadMaintenanceStatus())
        check(current.lastStatus == "FAILED" && current.lastAttemptedRunAt == attempt) {
            "Retention maintenance attempt superseded"
        }
        check(current.lastSuccessfulRunAt?.isAfter(nowUtc) != true) {
            "Retention maintenance clock predates the last successful purge"
        }

        val requestedMinDay = todayUtc.minusDays((dailyRetentionDays - 1).toLong())
        val minKeptDay = maxOf(requestedMinDay, current.lastPurgedBeforeDay ?: requestedMinDay)
        val currentWeekMonday = todayUtc.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val previousWeekMonday = currentWeekMonday.minusWeeks(1)

        // Materialize completed weeks that are still within daily retention and not yet sealed.
        val unsealedCandidateWeeks = collectCandidateCompletedWeeks(minKeptDay, previousWeekMonday)
        for (weekMonday in unsealedCandidateWeeks) {
            // Exclusive lock for this week so no concurrent daily increment can land after closure reads.
            jdbc.query("SELECT pg_advisory_xact_lock(?)", { _, _ -> Unit }, weekLockKey(weekMonday))

            val alreadySealed = jdbc.query(
                "SELECT 1 FROM funnel_sealed_week WHERE week_start = ?",
                { _, _ -> true },
                Date.valueOf(weekMonday),
            ).isNotEmpty()
            if (alreadySealed) continue

            val weekEndInclusive = weekMonday.plusDays(6)
            val weekEndExclusive = weekMonday.plusDays(7)
            val isExpiredWeek = isWeekExpired(weekEndExclusive, todayUtc, weeklyRetentionMonths)
            if (isExpiredWeek) continue

            // If outage caused daily retention to already purge part of this week before sealing, withhold it cleanly.
            val lastPurgedBeforeDay = loadLastPurgedBeforeDay()
            val missingLeadingDays = lastPurgedBeforeDay != null && weekMonday.isBefore(lastPurgedBeforeDay)
            if (missingLeadingDays || weekMonday.isBefore(minKeptDay)) {
                jdbc.update(
                    """
                    INSERT INTO funnel_sealed_week (week_start, status, sealed_at)
                    VALUES (?, ?, ?)
                    ON CONFLICT (week_start) DO NOTHING
                    """.trimIndent(),
                    Date.valueOf(weekMonday),
                    SealedWeekStatus.INCOMPLETE_WITHHELD.name,
                    Timestamp.from(nowUtc),
                )
                continue
            }

            // Deterministic replacement for a not-yet-sealed week from its 7 daily rows.
            jdbc.update(
                "DELETE FROM funnel_counter WHERE period_type = 'WEEK' AND period_start = ?",
                Date.valueOf(weekMonday),
            )
            jdbc.update(
                """
                INSERT INTO funnel_counter (period_type, period_start, event, count)
                SELECT 'WEEK', ?, event, LEAST(SUM(count), 9223372036854775807)::BIGINT
                FROM funnel_counter
                WHERE period_type = 'DAY'
                  AND period_start >= ?
                  AND period_start <= ?
                GROUP BY event
                HAVING SUM(count) > 0
                """.trimIndent(),
                Date.valueOf(weekMonday),
                Date.valueOf(weekMonday),
                Date.valueOf(weekEndInclusive),
            )
            jdbc.update(
                """
                INSERT INTO funnel_sealed_week (week_start, status, sealed_at)
                VALUES (?, ?, ?)
                ON CONFLICT (week_start) DO NOTHING
                """.trimIndent(),
                Date.valueOf(weekMonday),
                SealedWeekStatus.FINALIZED.name,
                Timestamp.from(nowUtc),
            )
        }

        // Hard-delete expired daily rows: retain at most dailyRetentionDays UTC calendar days including today.
        jdbc.update(
            "DELETE FROM funnel_counter WHERE period_type = 'DAY' AND period_start < ?",
            Date.valueOf(minKeptDay),
        )

        // Hard-delete expired weekly rows: retain at most weeklyRetentionMonths from ISO week end (week_start + 7 days).
        // Subtracting months gives only a candidate. Several month-end dates can expire on the same day.
        val candidate = todayUtc.minusMonths(weeklyRetentionMonths)
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val requestedMinWeek = if (isWeekExpired(candidate.plusWeeks(1), todayUtc, weeklyRetentionMonths)) {
            candidate.plusWeeks(1)
        } else {
            candidate
        }
        val minKeptWeekStart = maxOf(requestedMinWeek, current.lastPurgedBeforeWeek ?: requestedMinWeek)
        jdbc.update(
            "DELETE FROM funnel_counter WHERE period_type = 'WEEK' AND period_start < ?",
            Date.valueOf(minKeptWeekStart),
        )
        jdbc.update("DELETE FROM funnel_sealed_week WHERE week_start < ?", Date.valueOf(minKeptWeekStart))

        jdbc.update(
            """
            INSERT INTO funnel_maintenance_state (
                job_name, last_successful_run_at, last_attempted_run_at, last_status,
                last_purged_before_day, last_purged_before_week
            )
            VALUES (?, ?, ?, 'OK', ?, ?)
            ON CONFLICT (job_name) DO UPDATE SET
                last_successful_run_at = EXCLUDED.last_successful_run_at,
                last_attempted_run_at = EXCLUDED.last_attempted_run_at,
                last_status = 'OK',
                last_purged_before_day = EXCLUDED.last_purged_before_day,
                last_purged_before_week = EXCLUDED.last_purged_before_week
            """.trimIndent(),
            JOB_NAME,
            Timestamp.from(nowUtc),
            Timestamp.from(attempt),
            Date.valueOf(minKeptDay),
            Date.valueOf(minKeptWeekStart),
        )

        FunnelMaintenanceStatus(
            lastSuccessfulRunAt = nowUtc,
            lastAttemptedRunAt = attempt,
            lastStatus = "OK",
            lastPurgedBeforeDay = minKeptDay,
            lastPurgedBeforeWeek = minKeptWeekStart,
        )
    })

    // Recheck under the maintenance lock in case the service's SLA check preceded a failed job.
    private fun maintenanceAccessStatus(): FunnelMaintenanceStatus? {
        jdbc.query("SELECT pg_advisory_xact_lock_shared(?)", { _, _ -> Unit }, MAINTENANCE_LOCK_KEY)
        return loadMaintenanceStatus()?.takeIf { it.lastStatus == "OK" }
    }

    @Transactional
    override fun withholdWeekForDisclosure(weekStart: LocalDate, nowUtc: Instant, weeklyRetentionMonths: Long) {
        val todayUtc = LocalDate.ofInstant(nowUtc, ZoneOffset.UTC)
        if (isWeekExpired(weekStart.plusDays(7), todayUtc, weeklyRetentionMonths)) return
        // Serialize with the purge before checking its persisted boundary. A FAILED
        // checkpoint must not prevent withholding a retained week, but a stale caller
        // must never recreate a seal that a successful purge already removed.
        jdbc.query("SELECT pg_advisory_xact_lock_shared(?)", { _, _ -> Unit }, MAINTENANCE_LOCK_KEY)
        val retainedFrom = loadMaintenanceStatus()?.lastPurgedBeforeWeek
        if (retainedFrom != null && weekStart.isBefore(retainedFrom)) return
        jdbc.query("SELECT pg_advisory_xact_lock(?)", { _, _ -> Unit }, weekLockKey(weekStart))
        jdbc.update(
            """
            INSERT INTO funnel_sealed_week (week_start, status, sealed_at)
            VALUES (?, ?, ?)
            ON CONFLICT (week_start) DO UPDATE SET
                status = EXCLUDED.status,
                sealed_at = EXCLUDED.sealed_at
            """.trimIndent(),
            Date.valueOf(weekStart),
            SealedWeekStatus.DISCLOSURE_WITHHELD.name,
            Timestamp.from(nowUtc),
        )
    }

    @Transactional
    override fun loadFinalizedWeekCounts(
        weekStart: LocalDate,
        todayUtc: LocalDate,
        weeklyRetentionMonths: Long,
    ): Map<FunnelEvent, Long>? {
        val weekEndExclusive = weekStart.plusDays(7)
        if (isWeekExpired(weekEndExclusive, todayUtc, weeklyRetentionMonths)) {
            return null
        }
        val retainedFrom = maintenanceAccessStatus()?.lastPurgedBeforeWeek
        if (retainedFrom == null || weekStart.isBefore(retainedFrom)) return null
        // Match disclosure's exclusive week lock: reads linearize before or after withholding.
        jdbc.query("SELECT pg_advisory_xact_lock_shared(?)", { _, _ -> Unit }, weekLockKey(weekStart))
        val status = loadSealedWeekStatus(weekStart)
        if (status != SealedWeekStatus.FINALIZED) {
            return null
        }
        val rows = jdbc.query(
            """
            SELECT event, count
            FROM funnel_counter
            WHERE period_type = 'WEEK' AND period_start = ?
            """.trimIndent(),
            { rs, _ -> rs.getString("event") to rs.getLong("count") },
            Date.valueOf(weekStart),
        )
        val result = mutableMapOf<FunnelEvent, Long>()
        for ((wireName, count) in rows) {
            val event = FunnelEvent.fromWireName(wireName) ?: continue
            result[event] = count
        }
        return result
    }

    override fun hasRetainedData(): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM funnel_counter) OR EXISTS (SELECT 1 FROM funnel_sealed_week) OR EXISTS (SELECT 1 FROM funnel_maintenance_state)",
        Boolean::class.java,
    ) == true

    override fun loadMaintenanceStatus(): FunnelMaintenanceStatus? = jdbc.query(
        """
        SELECT last_successful_run_at, last_attempted_run_at, last_status, last_purged_before_day, last_purged_before_week
        FROM funnel_maintenance_state
        WHERE job_name = ?
        """.trimIndent(),
        { rs, _ ->
            FunnelMaintenanceStatus(
                lastSuccessfulRunAt = rs.getTimestamp("last_successful_run_at")?.toInstant(),
                lastAttemptedRunAt = rs.getTimestamp("last_attempted_run_at")?.toInstant(),
                lastStatus = rs.getString("last_status"),
                lastPurgedBeforeDay = rs.getDate("last_purged_before_day")?.toLocalDate(),
                lastPurgedBeforeWeek = rs.getDate("last_purged_before_week")?.toLocalDate(),
            )
        },
        JOB_NAME,
    ).firstOrNull()

    override fun loadSealedWeekStatus(weekStart: LocalDate): SealedWeekStatus? = jdbc.query(
        "SELECT status FROM funnel_sealed_week WHERE week_start = ?",
        { rs, _ -> SealedWeekStatus.valueOf(rs.getString("status")) },
        Date.valueOf(weekStart),
    ).firstOrNull()

    private fun loadLastPurgedBeforeDay(): LocalDate? = jdbc.query(
        "SELECT last_purged_before_day FROM funnel_maintenance_state WHERE job_name = ?",
        { rs, _ -> rs.getDate("last_purged_before_day")?.toLocalDate() },
        JOB_NAME,
    ).firstOrNull()

    private fun collectCandidateCompletedWeeks(minKeptDay: LocalDate, previousWeekMonday: LocalDate): List<LocalDate> {
        val weeks = linkedSetOf<LocalDate>()
        // Always include the immediately completed ISO week so zero/absent weeks are explicitly sealed.
        weeks += previousWeekMonday
        val earliestDay = jdbc.query(
            "SELECT MIN(period_start) AS min_day FROM funnel_counter WHERE period_type = 'DAY'",
            { rs, _ -> rs.getDate("min_day")?.toLocalDate() },
        ).firstOrNull()
        val startMonday = listOfNotNull(earliestDay, minKeptDay)
            .minOrNull()
            ?.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            ?: previousWeekMonday
        var cursor = startMonday
        while (!cursor.isAfter(previousWeekMonday)) {
            weeks += cursor
            cursor = cursor.plusWeeks(1)
        }
        return weeks.sorted()
    }

    private fun isWeekExpired(weekEndExclusive: LocalDate, todayUtc: LocalDate, weeklyRetentionMonths: Long): Boolean {
        return !todayUtc.isBefore(weekEndExclusive.plusMonths(weeklyRetentionMonths))
    }

    companion object {
        private const val JOB_NAME = "anonymous_funnel_daily_maintenance"
        private const val MAINTENANCE_LOCK_KEY = 717_000_001L
        private const val WEEK_LOCK_NAMESPACE = 717_100_000L

        private fun weekLockKey(weekMonday: LocalDate): Long = WEEK_LOCK_NAMESPACE + weekMonday.toEpochDay()
    }
}
