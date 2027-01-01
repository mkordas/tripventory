package io.tripventory.briefing

import io.tripventory.shared.api.BriefingFeatureFlagsDto
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component

/**
 * Independent TV-1198 feature flags. Disabling or failing one module preserves the others and v1 facts.
 * [speedtestExternalImport] defaults to `false` until commercial Ookla permission is confirmed.
 */
@Component
class BriefingFeatureFlags(
    @Value("\${tripventory.briefing.details-enabled:true}") val details: Boolean = true,
    @Value("\${tripventory.briefing.lounges-enabled:true}") val lounges: Boolean = true,
    @Value("\${tripventory.briefing.baggage-stats-enabled:true}") val baggageStats: Boolean = true,
    @Value("\${tripventory.briefing.wifi-reports-enabled:true}") val wifiReports: Boolean = true,
    @Value("\${tripventory.briefing.speedtest-external-import:false}") val speedtestExternalImport: Boolean = false,
    @Value("\${tripventory.briefing.terminal-alerts-enabled:true}") val terminalAlerts: Boolean = true,
    @Value("\${tripventory.briefing.owner-user-ids:}") private val ownerUserIdsRaw: String = "",
) {
    private val ownerUserIds: Set<String> = ownerUserIdsRaw
        .split(",")
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .toSet()

    fun isOwner(userId: String): Boolean = userId in ownerUserIds

    fun toDto(): BriefingFeatureFlagsDto = BriefingFeatureFlagsDto(
        details = details,
        lounges = lounges,
        baggageStats = baggageStats,
        wifiReports = wifiReports,
        speedtestExternalImport = speedtestExternalImport,
        terminalAlerts = terminalAlerts,
    )
}
