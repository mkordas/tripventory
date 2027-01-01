package io.tripventory.telemetry.domain

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Configuration for anonymous aggregate funnel metrics (TV-716 / TV-717).
 *
 * Disabled by default ([enabled] = false). Production activation is gated by TV-718.
 */
@ConfigurationProperties("telemetry.funnels")
data class FunnelTelemetryProperties(
    val enabled: Boolean = false,
    val shareEventApproved: Boolean = false,
    val founderEventApproved: Boolean = false,
    val perSourcePerMinute: Int = 30,
    val servicePerMinute: Int = 300,
    val maxSourceKeys: Int = 10_000,
    val sourceKeyTtl: Duration = Duration.ofMinutes(5),
    val maxConcurrentIngests: Int = 32,
    val minReportCountK: Long = 20L,
    val dailyRetentionDays: Int = 35,
    val weeklyRetentionMonths: Long = 13L,
    val maintenanceStaleThreshold: Duration = Duration.ofHours(36),
    /**
     * Reserved/unused until TV-718 verifies forwarding-chain sanitization at the actual ingress.
     * Forwarding headers are never trusted by anonymous funnel ingestion regardless of this value.
     */
    val trustedProxies: List<String> = emptyList(),
    val operatorAccessEnabled: Boolean = false,
) {
    init {
        require(perSourcePerMinute in 1..10_000) { "perSourcePerMinute must be in 1..10_000" }
        require(servicePerMinute in 1..100_000) { "servicePerMinute must be in 1..100_000" }
        require(maxSourceKeys in 1..100_000) { "maxSourceKeys must be in 1..100_000" }
        require(sourceKeyTtl > Duration.ZERO && sourceKeyTtl <= Duration.ofMinutes(5)) { "sourceKeyTtl must be positive and at most five minutes" }
        require(maxConcurrentIngests in 1..1_024) { "maxConcurrentIngests must be in 1..1_024" }
        require(minReportCountK >= 20L) { "minReportCountK must be >= 20" }
        require(dailyRetentionDays in 7..35) { "dailyRetentionDays must be in 7..35" }
        require(weeklyRetentionMonths in 1L..13L) { "weeklyRetentionMonths must be in 1..13" }
        require(!maintenanceStaleThreshold.isNegative && !maintenanceStaleThreshold.isZero) {
            "maintenanceStaleThreshold must be positive"
        }
    }
}
