package io.tripventory.compose.briefing

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.airportBriefingForIdentity
import io.tripventory.shared.api.AirportKnowledgeDto
import io.tripventory.shared.api.BaggageCheckAggregateDto
import io.tripventory.shared.api.WifiQualityAggregateDto

internal data class AirportCommunityProjection(
    val baggage: List<BaggageCheckAggregateDto>,
    val wifi: List<Pair<String?, WifiQualityAggregateDto>>,
) {
    val hasContent: Boolean get() = baggage.isNotEmpty() || wifi.isNotEmpty()
}

/** Defensive display projection: never treat a small cohort, another airport or unknown network as measured. */
internal fun airportCommunityForIdentity(
    knowledge: AirportKnowledgeDto?, airportId: String, iata: String?,
): AirportCommunityProjection {
    if (iata == null || knowledge?.airportId != airportId) return AirportCommunityProjection(emptyList(), emptyList())
    val networks = airportBriefingForIdentity(knowledge, airportId, iata)?.wifiNetworks.orEmpty().associateBy { it.networkId }
    val baggage = knowledge.baggageAggregates.orEmpty().filter {
        it.airportIata == iata && it.publishable && (it.uniquePersons ?: 0) >= 5
    }
    val wifi = knowledge.wifiAggregates.orEmpty().mapNotNull { item ->
        if (item.airportIata != iata) return@mapNotNull null
        val network = networks[item.networkId] ?: return@mapNotNull null
        val published = item.publishable && (item.uniquePersons ?: 0) >= 5
        val pinned = item.ownerPinnedReport?.takeUnless { it.measurementExpired }
        if (!published && pinned == null) return@mapNotNull null
        (network.ssid ?: network.networkLabel) to item
    }
    return AirportCommunityProjection(baggage, wifi)
}

@Composable
internal fun AirportCommunitySummary(projection: AirportCommunityProjection, modifier: Modifier = Modifier) {
    if (!projection.hasContent) return
    val strings = LocalUiStrings.current
    fun metric(value: Double?): String = value?.takeIf { it.isFinite() && it >= 0.0 }
        ?.let { strings.decimal(it, 1) } ?: strings.text("airport.unknown")
    fun rate(value: Double?): String = value?.takeIf { it.isFinite() && it in 0.0..1.0 }
        ?.let { strings.decimal(it * 100, 0) + "%" } ?: strings.text("airport.unknown")
    Surface(
        modifier = modifier.fillMaxWidth().testTag("airport-community-summary"),
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (projection.baggage.isNotEmpty()) {
                Text(strings.text("briefing.baggage.title"), style = MaterialTheme.typography.titleSmall)
                projection.baggage.forEach { report ->
                    Text(report.operatingAirline, style = MaterialTheme.typography.titleSmall)
                    Text(strings.text("briefing.community.sample", report.uniquePersons ?: 0, report.windowDays), style = MaterialTheme.typography.bodySmall)
                    Text("${strings.text("briefing.baggage.dimension")}: ${rate(report.dimensionRate)}", style = MaterialTheme.typography.bodySmall)
                    Text("${strings.text("briefing.baggage.weight")}: ${rate(report.weightRate)}", style = MaterialTheme.typography.bodySmall)
                }
                Text(strings.text("briefing.community.not_guarantee"), style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (projection.wifi.isNotEmpty()) {
                Text(strings.text("briefing.wifi.title"), style = MaterialTheme.typography.titleSmall)
                projection.wifi.forEach { (name, report) ->
                    Text(name ?: strings.text("airport.unknown"), style = MaterialTheme.typography.titleSmall)
                    if (report.publishable && (report.uniquePersons ?: 0) >= 5) {
                        Text(strings.text("briefing.community.sample", report.uniquePersons ?: 0, report.windowDays), style = MaterialTheme.typography.bodySmall)
                        Text(strings.text("briefing.wifi.download_median", metric(report.medianDownloadMbps)), style = MaterialTheme.typography.bodySmall)
                        Text(strings.text("briefing.wifi.upload_median", metric(report.medianUploadMbps)), style = MaterialTheme.typography.bodySmall)
                        Text(strings.text("briefing.wifi.download_mean", metric(report.meanDownloadMbps)), style = MaterialTheme.typography.bodySmall)
                        Text(strings.text("briefing.wifi.upload_mean", metric(report.meanUploadMbps)), style = MaterialTheme.typography.bodySmall)
                    }
                    report.ownerPinnedReport?.takeUnless { it.measurementExpired }?.let { pinned ->
                        Text(strings.text("briefing.wifi.owner_verified"), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary)
                        // Show only measurement data, never raw submitted login notes, report IDs or unverified ads.
                        Text(strings.text("briefing.wifi.owner_measurement", metric(pinned.downloadMbps), metric(pinned.uploadMbps)),
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
