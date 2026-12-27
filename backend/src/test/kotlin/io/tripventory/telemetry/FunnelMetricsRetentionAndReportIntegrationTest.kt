package io.tripventory.telemetry

import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.tripventory.backend.TripventoryApplication
import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.telemetry.application.FunnelIncrementResult
import io.tripventory.telemetry.application.FunnelIngestOutcome
import io.tripventory.telemetry.application.FunnelTelemetryService
import io.tripventory.telemetry.domain.FunnelReportCell
import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import io.tripventory.telemetry.domain.FunnelVolumeRatio
import io.tripventory.telemetry.domain.SealedWeekStatus
import io.tripventory.telemetry.infrastructure.jdbc.JdbcFunnelCounterRepository
import io.tripventory.testing.SharedPostgisContainer
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.sql.SQLException
import java.util.concurrent.TimeUnit
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Testcontainers
import java.sql.Date
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.Callable
import java.util.concurrent.Executors

@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = [TripventoryApplication::class], webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@ActiveProfiles("local")
class FunnelMetricsRetentionAndReportIntegrationTest {

    @Autowired
    private lateinit var jdbc: JdbcTemplate

    @Autowired
    private lateinit var repository: JdbcFunnelCounterRepository

    @Autowired
    private lateinit var transactionManager: PlatformTransactionManager

    @BeforeEach
    fun clean() {
        jdbc.update("DELETE FROM funnel_counter")
        jdbc.update("DELETE FROM funnel_sealed_week")
        jdbc.update("DELETE FROM funnel_maintenance_state")
    }

    @Test
    fun `database constraints reject unknown events, negative counts, and non-Monday week starts`() {
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update(
                "INSERT INTO funnel_counter (period_type, period_start, event, count) VALUES ('DAY', DATE '2026-12-21', 'import_failed', 1)",
            )
        }
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update(
                "INSERT INTO funnel_counter (period_type, period_start, event, count) VALUES ('DAY', DATE '2026-12-21', 'import_started', -1)",
            )
        }
        // 2026-12-22 is a Tuesday -> rejected for WEEK.
        assertThrows(DataIntegrityViolationException::class.java) {
            jdbc.update(
                "INSERT INTO funnel_counter (period_type, period_start, event, count) VALUES ('WEEK', DATE '2026-12-22', 'import_started', 1)",
            )
        }
    }

    @Test
    fun `concurrent increments are atomic and overflow-safe`() {
        val day = LocalDate.of(2026, 12, 24)
        val minAllowed = day.minusDays(34)
        repository.runDailyMaintenance(day.atStartOfDay().toInstant(ZoneOffset.UTC), day, 35, 13)
        val pool = Executors.newFixedThreadPool(8)
        try {
            val tasks = (1..40).map {
                Callable {
                    repository.incrementDaily(FunnelEvent.FEATURE_OPENED_EXPLORE, day, minAllowed)
                }
            }
            val results = pool.invokeAll(tasks).map { it.get() }
            assertTrue(results.all { it == FunnelIncrementResult.INCREMENTED })
        } finally {
            pool.shutdownNow()
        }
        val count = jdbc.queryForObject(
            "SELECT count FROM funnel_counter WHERE period_type = 'DAY' AND period_start = ? AND event = 'feature_opened_explore'",
            Long::class.java,
            Date.valueOf(day),
        )
        assertEquals(40L, count)

        // Overflow safety at Long.MAX_VALUE.
        jdbc.update(
            "UPDATE funnel_counter SET count = ? WHERE period_type = 'DAY' AND period_start = ? AND event = 'feature_opened_explore'",
            Long.MAX_VALUE,
            Date.valueOf(day),
        )
        assertEquals(
            FunnelIncrementResult.DROPPED_OVERFLOW,
            repository.incrementDaily(FunnelEvent.FEATURE_OPENED_EXPLORE, day, minAllowed),
        )
    }

    @Test
    fun `maintenance seals completed weeks once, enforces retention boundaries, and drops late sealed-week writes`() {
        // 2026-12-21 is Monday; 2026-12-14..2026-12-20 is the previous full ISO week.
        val closedWeekMonday = LocalDate.of(2026, 12, 14)
        val today = LocalDate.of(2026, 12, 24) // Thursday of next week
        val now = today.atTime(1, 0).toInstant(ZoneOffset.UTC)

        // Seed daily counts inside closed week (sum = 25 for import_started, 30 for import_commit_succeeded -> ratio > 100%, 19 for onboarding_shown -> withheld).
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('DAY', ?, 'import_started', 10), ('DAY', ?, 'import_started', 15)",
            Date.valueOf(closedWeekMonday),
            Date.valueOf(closedWeekMonday.plusDays(3)),
        )
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('DAY', ?, 'import_commit_succeeded', 30)",
            Date.valueOf(closedWeekMonday.plusDays(1)),
        )
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('DAY', ?, 'onboarding_shown', 19)",
            Date.valueOf(closedWeekMonday.plusDays(2)),
        )
        // Seed expired daily row (35 days ago: 2026-11-19 < 2026-11-20) and boundary kept row (34 days ago: 2026-11-20).
        val expiredDay = today.minusDays(35)
        val keptBoundaryDay = today.minusDays(34)
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('DAY', ?, 'feature_opened_sets', 5), ('DAY', ?, 'feature_opened_sets', 7)",
            Date.valueOf(expiredDay),
            Date.valueOf(keptBoundaryDay),
        )
        // Seed expired weekly row (> 13 months old).
        val expiredWeek = LocalDate.of(2025, 11, 10) // end 2025-11-17 <= 2025-11-24
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('WEEK', ?, 'feature_opened_flights', 50)",
            Date.valueOf(expiredWeek),
        )
        jdbc.update(
            "INSERT INTO funnel_sealed_week VALUES (?, 'FINALIZED', ?)",
            Date.valueOf(expiredWeek),
            Timestamp.from(now.minus(Duration.ofDays(380))),
        )

        // Run daily maintenance twice to prove idempotence (never adds weekly total to itself).
        repository.runDailyMaintenance(now, today, dailyRetentionDays = 35, weeklyRetentionMonths = 13)
        repository.runDailyMaintenance(now.plusSeconds(60), today, dailyRetentionDays = 35, weeklyRetentionMonths = 13)

        assertEquals(SealedWeekStatus.FINALIZED, repository.loadSealedWeekStatus(closedWeekMonday))
        val weeklyImportStarted = jdbc.queryForObject(
            "SELECT count FROM funnel_counter WHERE period_type = 'WEEK' AND period_start = ? AND event = 'import_started'",
            Long::class.java,
            Date.valueOf(closedWeekMonday),
        )
        assertEquals(25L, weeklyImportStarted)

        // Expired daily & weekly rows purged; boundary day retained.
        val expiredDayRemaining = jdbc.queryForObject(
            "SELECT COUNT(*) FROM funnel_counter WHERE period_type = 'DAY' AND period_start = ?",
            Int::class.java,
            Date.valueOf(expiredDay),
        )
        assertEquals(0, expiredDayRemaining)
        val boundaryDayRemaining = jdbc.queryForObject(
            "SELECT COUNT(*) FROM funnel_counter WHERE period_type = 'DAY' AND period_start = ?",
            Int::class.java,
            Date.valueOf(keptBoundaryDay),
        )
        assertEquals(1, boundaryDayRemaining)
        val expiredWeekRemaining = jdbc.queryForObject(
            "SELECT COUNT(*) FROM funnel_counter WHERE period_type = 'WEEK' AND period_start = ?",
            Int::class.java,
            Date.valueOf(expiredWeek),
        )
        assertEquals(0, expiredWeekRemaining)

        // Late increment into sealed week is dropped.
        assertEquals(
            FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED,
            repository.incrementDaily(FunnelEvent.IMPORT_STARTED, closedWeekMonday.plusDays(2), today.minusDays(34)),
        )

        // Reporting: k=20 suppression, ratio > 100% preserved, current week unavailable, disclosure withholding hides entire week.
        val service = FunnelTelemetryService(
            properties = FunnelTelemetryProperties(enabled = true, minReportCountK = 20L),
            repository = repository,
            metrics = SimpleMeterRegistry(),
            clock = Clock.fixed(now.plusSeconds(60), ZoneOffset.UTC),
        )
        service.runDailyMaintenance()
        val report = service.getFinalizedWeeklyReport(closedWeekMonday)
        assertNotNull(report)
        assertEquals(FunnelReportCell.Published(25L), report!!.counts[FunnelEvent.IMPORT_STARTED])
        assertEquals(FunnelReportCell.Published(30L), report.counts[FunnelEvent.IMPORT_COMMIT_SUCCEEDED])
        assertEquals(FunnelReportCell.Withheld, report.counts[FunnelEvent.ONBOARDING_SHOWN]) // 19 < 20
        assertEquals(FunnelReportCell.Withheld, report.counts[FunnelEvent.ONBOARDING_COMPLETED]) // absent/0

        val importSuccessRatio = report.eventVolumeRatios.first {
            it is FunnelVolumeRatio.Published &&
                it.numeratorEvent == FunnelEvent.IMPORT_COMMIT_SUCCEEDED &&
                it.denominatorEvent == FunnelEvent.IMPORT_STARTED
        } as FunnelVolumeRatio.Published
        assertEquals(1.2, importSuccessRatio.ratio, 0.0001) // 30 / 25 = 120%, never clamped!

        val onboardingRatio = report.eventVolumeRatios.first {
            it is FunnelVolumeRatio.Withheld && it.numeratorEvent == FunnelEvent.ONBOARDING_COMPLETED
        }
        assertNotNull(onboardingRatio)

        // Current unfinalized week cannot be reported.
        assertNull(service.getFinalizedWeeklyReport(LocalDate.of(2026, 12, 21)))

        // Disclosure withholding hides the entire week.
        service.withholdWeekForDisclosure(closedWeekMonday)
        assertNull(service.getFinalizedWeeklyReport(closedWeekMonday))
    }

    @Test
    fun `kill switch does not stop purge of previously retained data`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val properties = FunnelTelemetryProperties(enabled = false)
        val service = FunnelTelemetryService(properties, repository, SimpleMeterRegistry(), Clock.fixed(now, ZoneOffset.UTC))
        assertFalse(service.maintenanceNeeded())
        jdbc.update("INSERT INTO funnel_counter VALUES ('DAY', DATE '2026-10-01', 'import_started', 1)")
        assertTrue(service.maintenanceNeeded())
        io.tripventory.telemetry.api.FunnelMaintenanceLifecycle(properties, service).scheduledDailyMaintenance()
        assertEquals(0, jdbc.queryForObject("SELECT count(*) FROM funnel_counter", Int::class.java))
        assertEquals(FunnelIngestOutcome.DISABLED, service.ingest(FunnelEvent.IMPORT_STARTED))
    }

    @Test
    fun `missing successful retention maintenance fails closed before startup or after restore`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val service = FunnelTelemetryService(
            properties = FunnelTelemetryProperties(enabled = true),
            repository = repository,
            metrics = SimpleMeterRegistry(),
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )
        assertFalse(service.isRetentionSlaHealthy())
        assertEquals(FunnelIngestOutcome.UNAVAILABLE, service.ingest(FunnelEvent.FEATURE_OPENED_EXPLORE))
        assertNull(service.getFinalizedWeeklyReport(LocalDate.of(2026, 12, 14)))
        service.runDailyMaintenance()
        assertTrue(service.isRetentionSlaHealthy())
    }

    private fun serviceAt(clock: Clock) =
        FunnelTelemetryService(FunnelTelemetryProperties(enabled = true), repository, SimpleMeterRegistry(), clock)

    @Test
    fun `failed startup rolls back purge but closes peers until repair and requires local success`() {
        val before = Instant.parse("2023-02-27T23:59:59Z")
        val boundary = before.plusSeconds(1)
        val week = LocalDate.of(2022, 1, 24) // Exclusive Monday Jan 31 + 13 months = Feb 28.
        val recent = LocalDate.of(2023, 2, 13)
        jdbc.update("INSERT INTO funnel_sealed_week VALUES (?, 'FINALIZED', ?)", Date.valueOf(week), Timestamp.from(before))
        jdbc.update("INSERT INTO funnel_counter VALUES ('WEEK', ?, 'import_started', 25)", Date.valueOf(week))
        val peer = serviceAt(Clock.fixed(before, ZoneOffset.UTC))
        peer.runDailyMaintenance()
        assertEquals(FunnelReportCell.Published(25L), peer.getFinalizedWeeklyReport(week)?.counts?.get(FunnelEvent.IMPORT_STARTED))
        assertNotNull(peer.getFinalizedWeeklyReport(recent))

        val restarted = serviceAt(Clock.fixed(boundary, ZoneOffset.UTC))
        assertFalse(restarted.isRetentionSlaHealthy())
        assertNull(restarted.getFinalizedWeeklyReport(recent))
        assertEquals(FunnelIngestOutcome.UNAVAILABLE, restarted.ingest(FunnelEvent.IMPORT_STARTED))
        // Check expiry independently of SLA failure while the old rows and OK checkpoint still exist.
        assertNull(repository.loadFinalizedWeekCounts(week, LocalDate.of(2023, 2, 28), 13))
        jdbc.execute("ALTER TABLE funnel_maintenance_state ADD CONSTRAINT test_reject_success CHECK (last_status <> 'OK') NOT VALID")
        try {
            io.tripventory.telemetry.api.FunnelMaintenanceLifecycle(
                FunnelTelemetryProperties(enabled = true), restarted,
            ).onApplicationReady()
            val failed = checkNotNull(repository.loadMaintenanceStatus())
            assertEquals("FAILED", failed.lastStatus)
            assertEquals(before, failed.lastSuccessfulRunAt)
            assertEquals(boundary, failed.lastAttemptedRunAt)
            assertEquals(SealedWeekStatus.FINALIZED, repository.loadSealedWeekStatus(week))
            assertEquals(1, weeklyRows(week))
            for (instance in listOf(peer, restarted)) {
                assertFalse(instance.isRetentionSlaHealthy())
                assertEquals(FunnelIngestOutcome.UNAVAILABLE, instance.ingest(FunnelEvent.IMPORT_STARTED))
                assertNull(instance.getFinalizedWeeklyReport(recent))
            }
        } finally {
            jdbc.execute("ALTER TABLE funnel_maintenance_state DROP CONSTRAINT test_reject_success")
        }

        val repair = serviceAt(Clock.fixed(boundary, ZoneOffset.UTC))
        repair.runDailyMaintenance()
        assertNull(repository.loadSealedWeekStatus(week))
        assertEquals(0, weeklyRows(week))
        assertNotNull(repair.getFinalizedWeeklyReport(recent))
        assertFalse(restarted.isRetentionSlaHealthy())
        restarted.runDailyMaintenance()
        assertEquals(FunnelIngestOutcome.ACCEPTED, restarted.ingest(FunnelEvent.IMPORT_STARTED))
        assertNotNull(restarted.getFinalizedWeeklyReport(recent))
    }

    @Test
    fun `durable attempt closes peers before purge and a superseded attempt cannot reopen access`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val today = LocalDate.of(2026, 12, 24)
        val recent = LocalDate.of(2026, 12, 14)
        val service = serviceAt(Clock.fixed(now, ZoneOffset.UTC))
        service.runDailyMaintenance()
        assertTrue(service.isRetentionSlaHealthy())
        assertNotNull(service.getFinalizedWeeklyReport(recent))

        // Simulate process death after the first commit and before opening the purge transaction.
        val abandoned = repository.beginMaintenanceAttempt(now)
        assertFalse(service.isRetentionSlaHealthy())
        assertEquals(FunnelIngestOutcome.UNAVAILABLE, service.ingest(FunnelEvent.IMPORT_STARTED))
        assertNull(service.getFinalizedWeeklyReport(recent))
        assertNull(repository.loadFinalizedWeekCounts(recent, today, 13))
        assertEquals(FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED,
            repository.incrementDaily(FunnelEvent.IMPORT_STARTED, today, today.minusDays(34)))

        // A peer begins at exactly the same clock instant; attempt versions must still be distinct.
        val recovery = repository.beginMaintenanceAttempt(now)
        assertTrue(recovery.isAfter(abandoned))
        assertThrows(IllegalStateException::class.java) {
            repository.completeMaintenanceAttempt(abandoned, now, today, 35, 13)
        }
        assertFalse(service.isRetentionSlaHealthy())
        repository.completeMaintenanceAttempt(recovery, now, today, 35, 13)
        assertTrue(service.isRetentionSlaHealthy())
        assertNotNull(service.getFinalizedWeeklyReport(recent))
        assertThrows(IllegalStateException::class.java) {
            repository.completeMaintenanceAttempt(abandoned, now, today, 35, 13)
        }
        assertTrue(service.isRetentionSlaHealthy())
    }

    @Test
    fun `older clock cannot reverse a completed retention purge`() {
        val today = LocalDate.of(2026, 12, 24)
        val now = Instant.parse("2026-12-24T12:00:00Z")
        repository.runDailyMaintenance(now, today, 35, 13)
        val original = checkNotNull(repository.loadMaintenanceStatus())
        assertThrows(IllegalStateException::class.java) {
            repository.runDailyMaintenance(now.minusSeconds(86400), today.minusDays(1), 35, 13)
        }
        val blocked = checkNotNull(repository.loadMaintenanceStatus())
        assertEquals("FAILED", blocked.lastStatus)
        assertEquals(original.lastSuccessfulRunAt, blocked.lastSuccessfulRunAt)
        assertEquals(original.lastPurgedBeforeDay, blocked.lastPurgedBeforeDay)
        assertEquals(original.lastPurgedBeforeWeek, blocked.lastPurgedBeforeWeek)
        val repaired = repository.runDailyMaintenance(now, today, 35, 13)
        assertEquals(original.lastPurgedBeforeDay, repaired.lastPurgedBeforeDay)
        assertEquals(original.lastPurgedBeforeWeek, repaired.lastPurgedBeforeWeek)
    }

    @Test
    fun `persisted purge boundaries reject stale callers even with wider local retention`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val today = LocalDate.of(2026, 12, 24)
        // A peer may have a shorter approved retention configuration; another caller must
        // never reconstruct purged days or read restored weeks under a wider local policy.
        val status = repository.runDailyMaintenance(now, today, 7, 1)
        val dayFloor = checkNotNull(status.lastPurgedBeforeDay)
        val weekFloor = checkNotNull(status.lastPurgedBeforeWeek)
        // The entire older week (including its seal) has expired. The old implementation
        // would accept this unsealed day because its caller-provided floor is permissive.
        val expiredDay = weekFloor.minusDays(1)
        assertTrue(expiredDay.isBefore(dayFloor))
        assertNull(repository.loadSealedWeekStatus(weekFloor.minusWeeks(1)))
        assertEquals(FunnelIncrementResult.DROPPED_SEALED_OR_EXPIRED,
            repository.incrementDaily(FunnelEvent.IMPORT_STARTED, expiredDay, expiredDay.minusDays(34)))
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM funnel_counter WHERE period_type = 'DAY' AND period_start = ?",
            Int::class.java, Date.valueOf(expiredDay),
        ))
        // The current day is still accepted; this is not a blanket denial.
        assertEquals(FunnelIncrementResult.INCREMENTED,
            repository.incrementDaily(FunnelEvent.IMPORT_STARTED, today, dayFloor))

        // Simulate inconsistent/restored old aggregates after purge. Even if a stale caller's
        // local 13-month window and a seal would otherwise allow access, the shared floor wins.
        val expiredWeek = weekFloor.minusWeeks(1)
        for (week in listOf(expiredWeek, weekFloor)) {
            jdbc.update("INSERT INTO funnel_sealed_week VALUES (?, 'FINALIZED', ?) ON CONFLICT (week_start) DO NOTHING",
                Date.valueOf(week), Timestamp.from(now))
            jdbc.update("INSERT INTO funnel_counter VALUES ('WEEK', ?, 'import_started', 25) ON CONFLICT DO NOTHING",
                Date.valueOf(week))
        }
        assertNull(repository.loadFinalizedWeekCounts(expiredWeek, today, 13))
        assertEquals(25L, repository.loadFinalizedWeekCounts(weekFloor, today, 13)?.get(FunnelEvent.IMPORT_STARTED))
    }

    @Test
    fun `withholding never recreates expired seals but remains available while maintenance is failed`() {
        val before = Instant.parse("2023-02-27T23:59:59Z")
        val boundary = before.plusSeconds(1)
        val beforeDay = LocalDate.of(2023, 2, 27)
        val boundaryDay = LocalDate.of(2023, 2, 28)
        val expired = LocalDate.of(2022, 1, 24) // Exclusive Monday Jan 31 + 13 months = Feb 28.
        val retained = LocalDate.of(2023, 2, 13)
        repository.runDailyMaintenance(before, beforeDay, 35, 13)
        val attempt = repository.beginMaintenanceAttempt(boundary)
        assertEquals("FAILED", repository.loadMaintenanceStatus()?.lastStatus)
        // The last successful cutoff predates today's expiry; withholding still
        // cannot create an expired seal solely because the purge has not run.
        assertNull(repository.loadSealedWeekStatus(expired))
        repository.withholdWeekForDisclosure(expired, boundary, 13)
        assertNull(repository.loadSealedWeekStatus(expired))
        repository.withholdWeekForDisclosure(retained, boundary, 13)
        assertEquals(SealedWeekStatus.DISCLOSURE_WITHHELD, repository.loadSealedWeekStatus(retained))
        assertEquals("FAILED", repository.loadMaintenanceStatus()?.lastStatus)
        repository.completeMaintenanceAttempt(attempt, boundary, boundaryDay, 35, 13)
        assertNull(repository.loadSealedWeekStatus(expired))
        assertEquals(SealedWeekStatus.DISCLOSURE_WITHHELD, repository.loadSealedWeekStatus(retained))
        // A stale peer's local clock and wider policy still regard the old week
        // as eligible, but the committed purge boundary takes precedence.
        repository.withholdWeekForDisclosure(expired, before, 24)
        assertNull(repository.loadSealedWeekStatus(expired))
        assertNull(repository.loadFinalizedWeekCounts(retained, boundaryDay, 13))
    }

    @Test
    fun `report cannot bypass an in-flight disclosure seal`() {
        val now = Instant.parse("2026-12-24T12:00:00Z")
        val today = LocalDate.of(2026, 12, 24)
        val week = LocalDate.of(2026, 12, 14)
        val service = serviceAt(Clock.fixed(now, ZoneOffset.UTC))
        service.runDailyMaintenance()
        assertNotNull(service.getFinalizedWeeklyReport(week))
        val transaction = TransactionTemplate(transactionManager)
        val worker = Executors.newSingleThreadExecutor()
        try {
            transaction.executeWithoutResult {
                repository.withholdWeekForDisclosure(week, now, 13)
                val attempt = worker.submit<Boolean> {
                    val failure = assertThrows(Exception::class.java) {
                        transaction.executeWithoutResult {
                            jdbc.execute("SET LOCAL lock_timeout = '500ms'")
                            repository.loadFinalizedWeekCounts(week, today, 13)
                        }
                    }
                    generateSequence<Throwable>(failure) { it.cause }
                        .filterIsInstance<SQLException>().any { it.sqlState == "55P03" }
                }
                assertTrue(attempt.get(5, TimeUnit.SECONDS))
            }
            assertNull(service.getFinalizedWeeklyReport(week))
        } finally {
            worker.shutdownNow()
        }
    }

    private fun weeklyRows(week: LocalDate) = jdbc.queryForObject(
        "SELECT COUNT(*) FROM funnel_counter WHERE period_type = 'WEEK' AND period_start = ?",
        Int::class.java,
        Date.valueOf(week),
    )

    @Test
    fun `leap February expires January 30 week end on February 29 and keeps adjacent week`() {
        val week = LocalDate.of(2023, 1, 23)
        val next = week.plusWeeks(1)
        val before = Instant.parse("2024-02-28T23:59:59Z")
        for (start in listOf(week, next)) {
            jdbc.update("INSERT INTO funnel_sealed_week VALUES (?, 'FINALIZED', ?)", Date.valueOf(start), Timestamp.from(before))
            jdbc.update("INSERT INTO funnel_counter VALUES ('WEEK', ?, 'import_started', 20)", Date.valueOf(start))
        }
        val service = serviceAt(Clock.fixed(before, ZoneOffset.UTC))
        service.runDailyMaintenance()
        assertNotNull(service.getFinalizedWeeklyReport(week))
        val midnight = serviceAt(Clock.fixed(before.plusSeconds(1), ZoneOffset.UTC))
        midnight.runDailyMaintenance()
        assertNull(midnight.getFinalizedWeeklyReport(week))
        assertNull(repository.loadSealedWeekStatus(week))
        assertEquals(0, weeklyRows(week))
        assertEquals(1, weeklyRows(next))
        assertNotNull(midnight.getFinalizedWeeklyReport(next))
    }

    @Test
    fun `retention SLA breach fails closed for both ingestion and reporting`() {
        val closedWeekMonday = LocalDate.of(2026, 12, 14)
        val staleRunAt = Instant.parse("2026-12-20T00:05:00Z")
        val now = Instant.parse("2026-12-24T12:00:00Z") // > 36h stale!

        jdbc.update(
            "INSERT INTO funnel_sealed_week VALUES (?, 'FINALIZED', ?)",
            Date.valueOf(closedWeekMonday),
            Timestamp.from(staleRunAt),
        )
        jdbc.update(
            "INSERT INTO funnel_counter VALUES ('WEEK', ?, 'import_started', 30)",
            Date.valueOf(closedWeekMonday),
        )
        val service = FunnelTelemetryService(
            properties = FunnelTelemetryProperties(enabled = true, maintenanceStaleThreshold = Duration.ofHours(36)),
            repository = repository,
            metrics = SimpleMeterRegistry(),
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )
        service.runDailyMaintenance()
        assertTrue(service.isRetentionSlaHealthy())
        jdbc.update("UPDATE funnel_maintenance_state SET last_successful_run_at = ?", Timestamp.from(staleRunAt))
        assertEquals(FunnelIngestOutcome.UNAVAILABLE, service.ingest(FunnelEvent.FEATURE_OPENED_EXPLORE))
        assertNull(service.getFinalizedWeeklyReport(closedWeekMonday))
    }

    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun database(registry: DynamicPropertyRegistry) {
            registry.add("spring.datasource.url") { SharedPostgisContainer.jdbcUrlFor("tripventory_funnel_retention_test") }
            registry.add("spring.datasource.username") { SharedPostgisContainer.username }
            registry.add("spring.datasource.password") { SharedPostgisContainer.password }
        }
    }
}
