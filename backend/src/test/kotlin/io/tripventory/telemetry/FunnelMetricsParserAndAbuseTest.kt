package io.tripventory.telemetry

import io.tripventory.shared.telemetry.FunnelEvent
import io.tripventory.telemetry.application.FunnelAbuseLimiter
import io.tripventory.telemetry.domain.FunnelMaintenanceStatus
import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import io.tripventory.telemetry.domain.StrictFunnelPayloadParser
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

class FunnelMetricsParserAndAbuseTest {

    @Test
    fun `strict parser accepts exact allowlisted single-field JSON and rejects schema violations`() {
        val valid = StrictFunnelPayloadParser.parse("""{"event":"onboarding_shown"}""".toByteArray())
        assertEquals(StrictFunnelPayloadParser.ParseResult.Valid(FunnelEvent.ONBOARDING_SHOWN), valid)

        // Optional share event is rejected unless explicitly approved.
        assertEquals(
            StrictFunnelPayloadParser.ParseResult.Invalid,
            StrictFunnelPayloadParser.parse("""{"event":"feature_share_created"}""".toByteArray(), shareEventApproved = false),
        )
        assertEquals(
            StrictFunnelPayloadParser.ParseResult.Valid(FunnelEvent.FEATURE_SHARE_CREATED),
            StrictFunnelPayloadParser.parse("""{"event":"feature_share_created"}""".toByteArray(), shareEventApproved = true),
        )

        val founder = """{"event":"feature_opened_founder"}""".toByteArray()
        assertEquals(StrictFunnelPayloadParser.ParseResult.Invalid, StrictFunnelPayloadParser.parse(founder, shareEventApproved = true))
        assertEquals(StrictFunnelPayloadParser.ParseResult.Valid(FunnelEvent.FEATURE_OPENED_FOUNDER), StrictFunnelPayloadParser.parse(founder, founderEventApproved = true))

        val invalidPayloads = listOf(
            "",
            "{}",
            """{"event":"onboarding_shown","event":"import_started"}""", // duplicate key
            """{"event":"onboarding_shown","userId":"synth-1"}""", // unknown field
            """{"event":"onboarding_shown"}{}""", // trailing JSON
            """{"event":"onboarding_shown"} 123""", // trailing token
            """{"event":null}""",
            """{"event":123}""",
            """{"event":["onboarding_shown"]}""",
            """{"event":{"name":"onboarding_shown"}}""",
            """["onboarding_shown"]""",
            """{"event":"ONBOARDING_SHOWN"}""", // wrong case
            """{"event":"import_failed"}""", // unapproved candidate extension
            """{"event":"onboarding_world_reveal_shown"}""", // unapproved candidate extension
            """{"event":"onboarding_shown\u0000"}""", // control char
            """{"event":"\u+06fnboarding_shown"}""", // signed unicode escape
            """{"event":"\u-06fnboarding_shown"}""", // signed unicode escape
            """{"event":"onboarding_shown""", // unterminated
        )
        for (payload in invalidPayloads) {
            assertEquals(
                StrictFunnelPayloadParser.ParseResult.Invalid,
                StrictFunnelPayloadParser.parse(payload.toByteArray()),
                "Expected Invalid for payload: $payload",
            )
        }

        // Invalid UTF-8 byte sequence.
        val badUtf8 = byteArrayOf(0x7B, 0x22, 0x65, 0x76, 0x65, 0x6E, 0x74, 0x22, 0x3A, 0x22, 0xFF.toByte(), 0x22, 0x7D)
        assertEquals(StrictFunnelPayloadParser.ParseResult.Invalid, StrictFunnelPayloadParser.parse(badUtf8))

        // Oversized > 256 bytes rejected before parsing.
        val oversized = ("""{"event":"onboarding_shown","pad":"""" + "x".repeat(260) + """"}""").toByteArray()
        assertEquals(StrictFunnelPayloadParser.ParseResult.PayloadTooLarge, StrictFunnelPayloadParser.parse(oversized))
    }

    @Test
    fun `abuse limiter enforces per-source, global service, key-churn bounds and concurrency caps`() {
        var nowNanos = 1_000_000_000L
        val props = FunnelTelemetryProperties(
            enabled = true,
            perSourcePerMinute = 2,
            servicePerMinute = 5,
            maxSourceKeys = 2,
            sourceKeyTtl = Duration.ofSeconds(10),
            maxConcurrentIngests = 2,
        )
        val limiter = FunnelAbuseLimiter(props) { nowNanos }

        // Per-source bucket allows 2, rejects 3rd.
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.1"))
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.1"))
        assertFalse(limiter.tryAcquireRateLimit("198.51.100.1"))

        // Second source allowed, third source rejected when maxSourceKeys=2 is full within TTL.
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.2"))
        assertFalse(limiter.tryAcquireRateLimit("198.51.100.3"))
        assertEquals(2, limiter.trackedSourceKeyCount())

        // After TTL passes, stale keys evict so new source can enter (and service bucket refills).
        nowNanos += Duration.ofSeconds(60).toNanos()
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.3"))

        // Concurrency cap bounds concurrent DB writes.
        assertTrue(limiter.tryAcquireConcurrencyPermit())
        assertTrue(limiter.tryAcquireConcurrencyPermit())
        assertFalse(limiter.tryAcquireConcurrencyPermit())
        limiter.releaseConcurrencyPermit()
        assertTrue(limiter.tryAcquireConcurrencyPermit())
        limiter.releaseConcurrencyPermit()
        limiter.releaseConcurrencyPermit()
    }

    @Test
    fun `spamming source IP cannot exhaust global service budget for another source IP`() {
        val nowNanos = 1_000_000_000L
        val props = FunnelTelemetryProperties(
            enabled = true,
            perSourcePerMinute = 2,
            servicePerMinute = 3,
            maxSourceKeys = 10,
            sourceKeyTtl = Duration.ofSeconds(60),
        )
        val limiter = FunnelAbuseLimiter(props) { nowNanos }

        // Source A uses its 2 allowed tokens, then spams 10 more rejected requests.
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.10"))
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.10"))
        repeat(10) {
            assertFalse(limiter.tryAcquireRateLimit("198.51.100.10"))
        }

        // Source B must still be allowed because Source A's rejected spam never consumed serviceBucket.
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.20"))
        // Global service budget (3) is now exhausted.
        assertFalse(limiter.tryAcquireRateLimit("198.51.100.20"))
    }

    @Test
    fun `expired source keys are removed by scheduled purge even without new traffic`() {
        var now = 0L
        val limiter = FunnelAbuseLimiter(FunnelTelemetryProperties(sourceKeyTtl = Duration.ofSeconds(10))) { now }
        assertTrue(limiter.tryAcquireRateLimit("198.51.100.1"))
        assertEquals(1, limiter.trackedSourceKeyCount())
        now += Duration.ofSeconds(10).toNanos()
        limiter.purgeExpiredSourceKeys()
        assertEquals(0, limiter.trackedSourceKeyCount())
    }

    @Test
    fun `privacy configuration cannot lower suppression or extend ephemeral key retention`() {
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            FunnelTelemetryProperties(minReportCountK = 19L)
        }
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException::class.java) {
            FunnelTelemetryProperties(sourceKeyTtl = Duration.ofMinutes(6))
        }
    }

    @Test
    fun `unavailable maintenance state fails closed without exposing repository errors`() {
        val repository = org.mockito.Mockito.mock(io.tripventory.telemetry.application.FunnelCounterRepository::class.java)
        val clock = java.time.Clock.fixed(Instant.EPOCH, java.time.ZoneOffset.UTC)
        val service = io.tripventory.telemetry.application.FunnelTelemetryService(
            FunnelTelemetryProperties(enabled = true), repository, io.micrometer.core.instrument.simple.SimpleMeterRegistry(), clock,
        )
        org.mockito.Mockito.`when`(repository.runDailyMaintenance(Instant.EPOCH, LocalDate.EPOCH, 35, 13))
            .thenReturn(FunnelMaintenanceStatus(Instant.EPOCH, Instant.EPOCH, "OK", null, null))
        service.runDailyMaintenance()
        org.mockito.Mockito.`when`(repository.loadMaintenanceStatus()).thenThrow(IllegalStateException("synthetic outage"))
        assertFalse(service.isRetentionSlaHealthy())
        org.mockito.Mockito.verify(repository).loadMaintenanceStatus()
        assertEquals(io.tripventory.telemetry.application.FunnelIngestOutcome.UNAVAILABLE, service.ingest(FunnelEvent.IMPORT_STARTED))
    }

    @Test
    fun `maintenance lifecycle records failure metric without double-counting`() {
        val props = FunnelTelemetryProperties(enabled = true)
        val repository = org.mockito.Mockito.mock(io.tripventory.telemetry.application.FunnelCounterRepository::class.java)
        val registry = io.micrometer.core.instrument.simple.SimpleMeterRegistry()
        val service = io.tripventory.telemetry.application.FunnelTelemetryService(
            props, repository, registry, java.time.Clock.systemUTC(),
        )
        val lifecycle = io.tripventory.telemetry.api.FunnelMaintenanceLifecycle(props, service)

        org.mockito.Mockito.`when`(
            repository.runDailyMaintenance(
                org.mockito.ArgumentMatchers.any() ?: java.time.Instant.EPOCH,
                org.mockito.ArgumentMatchers.any() ?: java.time.LocalDate.EPOCH,
                org.mockito.ArgumentMatchers.anyInt(),
                org.mockito.ArgumentMatchers.anyLong(),
            ),
        ).thenThrow(IllegalStateException("synthetic db failure"))

        lifecycle.scheduledDailyMaintenance()
        assertEquals(1.0, registry.counter(io.tripventory.telemetry.application.FunnelTelemetryService.METRIC_MAINTENANCE_FAILURES).count())
        assertEquals(
            1.0,
            registry.counter(io.tripventory.telemetry.application.FunnelTelemetryService.METRIC_MAINTENANCE_RUN, "status", "failed").count(),
        )

        // Failure in maintenanceNeeded() is also counted once.
        org.mockito.Mockito.`when`(repository.hasRetainedData()).thenThrow(IllegalStateException("synthetic check failure"))
        val disabledProps = FunnelTelemetryProperties(enabled = false)
        val disabledService = io.tripventory.telemetry.application.FunnelTelemetryService(
            disabledProps, repository, registry, java.time.Clock.systemUTC(),
        )
        io.tripventory.telemetry.api.FunnelMaintenanceLifecycle(disabledProps, disabledService).scheduledDailyMaintenance()
        assertEquals(2.0, registry.counter(io.tripventory.telemetry.application.FunnelTelemetryService.METRIC_MAINTENANCE_FAILURES).count())
    }

}
