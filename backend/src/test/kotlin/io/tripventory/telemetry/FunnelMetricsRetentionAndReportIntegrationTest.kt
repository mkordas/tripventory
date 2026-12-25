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
        jdbc.update(
            """
            INSERT INTO funnel_maintenance_state (job_name, last_successful_run_at, last_attempted_run_at, last_status)
            VALUES ('anonymous_funnel_daily_maintenance', ?, ?, 'OK')
            """.trimIndent(),
            Timestamp.from(staleRunAt),
            Timestamp.from(staleRunAt),
        )

        val service = FunnelTelemetryService(
            properties = FunnelTelemetryProperties(enabled = true, maintenanceStaleThreshold = Duration.ofHours(36)),
            repository = repository,
            metrics = SimpleMeterRegistry(),
            clock = Clock.fixed(now, ZoneOffset.UTC),
        )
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
