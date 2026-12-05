package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.DashboardSummaryDto
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState
import io.tripventory.shared.domain.FlightStatisticsUiState
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.PendingMutation

/**
 * Travel-first, responsive dashboard overview (TV-032, TV-035, TV-066).
 *
 * Hierarchy:
 * 1. Primary: Visited countries/territories & visited places + Air distance (current year & all time)
 * 2. Primary insights: Yearly travel recap & 12-month flight activity chart (TV-054, TV-055)
 * 3. Secondary: Transport activities — neutral optional invitation when empty, never a zero-distance
 *    warning, and never mixed with air distance.
 * 4. Tertiary: Offline sync queue.
 */
@Composable
internal fun DashboardOverviewPanel(
    dashboardState: DashboardUiState,
    flightStatsState: FlightStatisticsUiState,
    selectedRecapYear: Int?,
    pendingMutations: List<PendingMutation>,
    syncMessage: String?,
    strings: UiStrings,
    onRetryDashboard: () -> Unit,
    onRetryFlightStats: () -> Unit,
    onSelectRecapYear: (Int?) -> Unit,
    onOpenPlaces: () -> Unit,
    onOpenFlights: () -> Unit,
    onOpenTransport: () -> Unit,
    onSyncNow: () -> Unit,
    onDiscardMutation: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().testTag("dashboard-overview"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        when (dashboardState.displayState) {
            DashboardDisplayState.LOADING -> {
                DashboardLoadingCard(strings)
            }

            DashboardDisplayState.ERROR_NO_CACHE -> {
                DashboardErrorCard(
                    message = dashboardState.errorMessage ?: strings.text(UiText.DASHBOARD_ERROR),
                    strings = strings,
                    onRetry = onRetryDashboard
                )
            }

            DashboardDisplayState.EMPTY -> {
                DashboardEmptyCard(
                    strings = strings,
                    onOpenFlights = onOpenFlights,
                    onOpenPlaces = onOpenPlaces
                )
            }

            DashboardDisplayState.READY,
            DashboardDisplayState.PARTIAL,
            DashboardDisplayState.READY_WITH_REFRESH_ERROR,
            DashboardDisplayState.PARTIAL_WITH_REFRESH_ERROR -> {
                val summary = dashboardState.summary
                if (summary != null) {
                    if (dashboardState.errorMessage != null) {
                        DashboardRefreshErrorBanner(
                            strings = strings,
                            onRetry = onRetryDashboard
                        )
                    }
                    if (summary.partialAirDistance && summary.flightsMissingDistance > 0) {
                        DashboardPartialBanner(
                            missingSegments = summary.flightsMissingDistance,
                            strings = strings
                        )
                    }
                }
            }
        }

        val summary = dashboardState.summary
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wideDashboard = maxWidth >= 720.dp
            if (wideDashboard && summary != null && !summary.isGenuinelyEmpty) {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("dashboard-hero-grid"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    VisitedFootprintCard(
                        summary = summary,
                        strings = strings,
                        onOpenPlaces = onOpenPlaces,
                        onOpenFlights = onOpenFlights,
                        modifier = Modifier.weight(0.44f)
                    )
                    FlightStatisticsCard(
                        uiState = flightStatsState,
                        strings = strings,
                        onRetry = onRetryFlightStats,
                        modifier = Modifier.weight(0.56f)
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth().testTag("dashboard-hero-stack"),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (summary != null && !summary.isGenuinelyEmpty) {
                        VisitedFootprintCard(
                            summary = summary,
                            strings = strings,
                            onOpenPlaces = onOpenPlaces,
                            onOpenFlights = onOpenFlights
                        )
                    }
                    FlightStatisticsCard(
                        uiState = flightStatsState,
                        strings = strings,
                        onRetry = onRetryFlightStats
                    )
                }
            }
        }

        flightStatsState.statistics?.let { stats ->
            MonthlyFlightActivityCard(
                statistics = stats,
                selectedYearOverride = selectedRecapYear,
                loading = flightStatsState.loading,
                strings = strings,
                onSelectYear = onSelectRecapYear
            )
        }

        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val wideSecondary = maxWidth >= 720.dp
            if (wideSecondary) {
                Row(
                    modifier = Modifier.fillMaxWidth().testTag("dashboard-secondary-grid"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    if (summary != null) {
                        TransportActivitiesSecondaryCard(
                            summary = summary,
                            strings = strings,
                            onOpenTransport = onOpenTransport,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    OfflineSyncStatusCard(
                        pendingMutations = pendingMutations,
                        syncMessage = syncMessage,
                        strings = strings,
                        onSyncNow = onSyncNow,
                        onDiscardMutation = onDiscardMutation,
                        modifier = Modifier.weight(1f)
                    )
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    if (summary != null) {
                        TransportActivitiesSecondaryCard(
                            summary = summary,
                            strings = strings,
                            onOpenTransport = onOpenTransport
                        )
                    }
                    OfflineSyncStatusCard(
                        pendingMutations = pendingMutations,
                        syncMessage = syncMessage,
                        strings = strings,
                        onSyncNow = onSyncNow,
                        onDiscardMutation = onDiscardMutation
                    )
                }
            }
        }
    }
}

@Composable
private fun DashboardLoadingCard(strings: UiStrings) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = Modifier.fillMaxWidth().testTag("dashboard-loading")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator()
            Text(strings.text(UiText.DASHBOARD_LOADING), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun DashboardErrorCard(
    message: String,
    strings: UiStrings,
    onRetry: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().testTag("dashboard-error")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = message,
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodyMedium
            )
            OutlinedButton(
                onClick = onRetry,
                modifier = Modifier.testTag("dashboard-retry")
            ) {
                Text(strings.text(UiText.DASHBOARD_RETRY))
            }
        }
    }
}

@Composable
private fun DashboardRefreshErrorBanner(
    strings: UiStrings,
    onRetry: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.errorContainer,
        modifier = Modifier.fillMaxWidth().testTag("dashboard-refresh-error")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = strings.text(UiText.DASHBOARD_REFRESH_ERROR),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("dashboard-retry")
            ) {
                Text(strings.text(UiText.DASHBOARD_RETRY))
            }
        }
    }
}

@Composable
private fun DashboardPartialBanner(
    missingSegments: Int,
    strings: UiStrings
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        modifier = Modifier.fillMaxWidth().testTag("dashboard-partial-banner")
    ) {
        Text(
            text = strings.text(UiText.DASHBOARD_PARTIAL_BANNER, missingSegments),
            color = MaterialTheme.colorScheme.onTertiaryContainer,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
        )
    }
}

@Composable
private fun DashboardEmptyCard(
    strings: UiStrings,
    onOpenFlights: () -> Unit,
    onOpenPlaces: () -> Unit
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("dashboard-empty")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(
                text = strings.text(UiText.DASHBOARD_EMPTY_TITLE),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = strings.text(UiText.DASHBOARD_EMPTY_BODY),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onOpenFlights,
                    modifier = Modifier.testTag("dashboard-empty-add-flight")
                ) {
                    Text(strings.text(UiText.DASHBOARD_OPEN_FLIGHTS))
                }
                OutlinedButton(
                    onClick = onOpenPlaces,
                    modifier = Modifier.testTag("dashboard-empty-open-places")
                ) {
                    Text(strings.text(UiText.DASHBOARD_OPEN_PLACES))
                }
            }
        }
    }
}

@Composable
private fun VisitedFootprintCard(
    summary: DashboardSummaryDto,
    strings: UiStrings,
    onOpenPlaces: () -> Unit,
    onOpenFlights: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth().testTag("dashboard-footprint-card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = strings.text(UiText.DASHBOARD_FOOTPRINT_TITLE),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FootprintCounterTile(
                    label = strings.text(UiText.DASHBOARD_VISITED_COUNTRIES),
                    value = summary.visitedCountries.toString(),
                    modifier = Modifier.weight(1f).testTag("dashboard-visited-countries")
                )
                FootprintCounterTile(
                    label = strings.text(UiText.DASHBOARD_VISITED_PLACES),
                    value = summary.visitedPlaces.toString(),
                    modifier = Modifier.weight(1f).testTag("dashboard-visited-places")
                )
            }
            Text(
                text = strings.text(UiText.FLIGHT_COUNT, summary.totalFlights),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.testTag("dashboard-total-flights")
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onOpenPlaces,
                    modifier = Modifier.testTag("dashboard-open-places")
                ) {
                    Text(strings.text(UiText.DASHBOARD_OPEN_PLACES))
                }
                TextButton(
                    onClick = onOpenFlights,
                    modifier = Modifier.testTag("dashboard-open-flights")
                ) {
                    Text(strings.text(UiText.DASHBOARD_OPEN_FLIGHTS))
                }
            }
        }
    }
}

@Composable
private fun FootprintCounterTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TransportActivitiesSecondaryCard(
    summary: DashboardSummaryDto,
    strings: UiStrings,
    onOpenTransport: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        modifier = modifier.fillMaxWidth().testTag("dashboard-transport-secondary-card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = strings.text(UiText.DASHBOARD_TRANSPORT_TITLE),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = strings.text(UiText.DASHBOARD_TRANSPORT_SECONDARY_BADGE),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!summary.hasTransportActivities) {
                // Neutral optional invitation — never a zero-distance warning or hero metric.
                Text(
                    text = strings.text(UiText.DASHBOARD_TRANSPORT_OPTIONAL_INVITATION),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("dashboard-transport-optional-invitation")
                )
            } else {
                Text(
                    text = strings.text(
                        UiText.DASHBOARD_TRANSPORT_RECORDED_SUMMARY,
                        summary.totalRoadTrips,
                        summary.completedRoadTrips
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.testTag("dashboard-transport-recorded-summary")
                )
                if (summary.activeRecordings > 0) {
                    Text(
                        text = strings.text(UiText.DASHBOARD_TRANSPORT_ACTIVE_RECORDINGS, summary.activeRecordings),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("dashboard-transport-active-recordings")
                    )
                }
                if (summary.gpsRecordedRoadDistanceKm > 0.0) {
                    Text(
                        text = strings.text(
                            UiText.DASHBOARD_TRANSPORT_GPS_DISTANCE,
                            strings.decimal(summary.gpsRecordedRoadDistanceKm, 1)
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("dashboard-transport-gps-distance")
                    )
                }
                Text(
                    text = strings.text(UiText.DASHBOARD_TRANSPORT_SEPARATE_NOTE),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            TextButton(
                onClick = onOpenTransport,
                modifier = Modifier.testTag("dashboard-open-transport")
            ) {
                Text(strings.text(UiText.DASHBOARD_TRANSPORT_OPEN))
            }
        }
    }
}

@Composable
private fun OfflineSyncStatusCard(
    pendingMutations: List<PendingMutation>,
    syncMessage: String?,
    strings: UiStrings,
    onSyncNow: () -> Unit,
    onDiscardMutation: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth().testTag("dashboard-offline-sync-card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(strings.text(UiText.OFFLINE_QUEUED, pendingMutations.size), fontWeight = FontWeight.SemiBold)
            syncMessage?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = onSyncNow, enabled = pendingMutations.isNotEmpty()) {
                Text(strings.text(UiText.SYNC_NOW))
            }
            pendingMutations.filter { it.state == MutationState.CONFLICT }.forEach { mutation ->
                Text(
                    strings.text(UiText.OFFLINE_CONFLICT, mutation.clientMutationId.take(8), strings.text(UiText.CONFLICT_REVIEW)),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(onClick = { onDiscardMutation(mutation.clientMutationId) }) {
                    Text(strings.text(UiText.DISCARD_QUEUED))
                }
            }
        }
    }
}
