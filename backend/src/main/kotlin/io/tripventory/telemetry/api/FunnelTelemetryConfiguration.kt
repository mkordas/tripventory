package io.tripventory.telemetry.api

import io.tripventory.telemetry.application.FunnelAbuseLimiter
import io.tripventory.telemetry.application.FunnelTelemetryService
import io.tripventory.telemetry.domain.FunnelTelemetryProperties
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/** Wires anonymous funnel configuration, ephemeral abuse limiter, and daily retention/closure maintenance. */
@Configuration
@EnableScheduling
@EnableConfigurationProperties(FunnelTelemetryProperties::class)
class FunnelTelemetryConfiguration {
    @Bean
    fun funnelAbuseLimiter(properties: FunnelTelemetryProperties): FunnelAbuseLimiter =
        FunnelAbuseLimiter(properties)

    @Bean
    fun funnelMaintenanceLifecycle(
        properties: FunnelTelemetryProperties,
        service: FunnelTelemetryService,
    ): FunnelMaintenanceLifecycle = FunnelMaintenanceLifecycle(properties, service)
}

/**
 * Runs retention purge and ISO week closure on startup (before serving collection/reports) and daily after UTC midnight.
 * Coordinates across multiple instances via the repository's transactional PostgreSQL advisory lock.
 */
class FunnelMaintenanceLifecycle(
    private val properties: FunnelTelemetryProperties,
    private val service: FunnelTelemetryService,
) {
    @EventListener(ApplicationReadyEvent::class)
    fun onApplicationReady() {
        runMaintenanceSafely()
    }

    @Scheduled(cron = "0 5 0 * * *", zone = "UTC")
    fun scheduledDailyMaintenance() {
        runMaintenanceSafely()
    }

    private fun runMaintenanceSafely() {
        val needed = try {
            service.maintenanceNeeded()
        } catch (_: Throwable) {
            service.recordMaintenanceFailureMetric()
            return
        }
        if (!needed) return
        // runDailyMaintenance() records its own failure metrics before rethrowing.
        runCatching { service.runDailyMaintenance() }
    }
}
