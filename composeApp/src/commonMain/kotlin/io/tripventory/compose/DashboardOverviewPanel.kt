package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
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
import io.tripventory.shared.domain.DashboardDisplayState
import io.tripventory.shared.domain.DashboardUiState

/**
 * Dashboard states around the Overview travel card (TV-032, TV-035, TV-066): the loading and error cards, the first-run
 * invitation and the refresh and partial-distance banners. The figures, the month chart and the year choice live in the
 * travel card itself; transport activities have their own screen and are never mixed with air distance.
 */
@Composable
internal fun DashboardOverviewPanel(
    dashboardState: DashboardUiState,
    strings: UiStrings,
    onRetryDashboard: () -> Unit,
    onOpenPlaces: () -> Unit,
    onOpenFlights: () -> Unit,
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
                    message = dashboardState.errorMessage ?: strings.text(UiTextWorld.DASHBOARD_ERROR),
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
            Text(strings.text(UiTextWorld.DASHBOARD_LOADING), style = MaterialTheme.typography.bodyMedium)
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
                Text(strings.text(UiTextWorld.DASHBOARD_RETRY))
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
                text = strings.text(UiTextWorld.DASHBOARD_REFRESH_ERROR),
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f)
            )
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag("dashboard-retry")
            ) {
                Text(strings.text(UiTextWorld.DASHBOARD_RETRY))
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
            text = strings.text(UiTextWorld.DASHBOARD_PARTIAL_BANNER, missingSegments),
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
                text = strings.text(UiTextWorld.DASHBOARD_EMPTY_TITLE),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Text(
                text = strings.text(UiTextWorld.DASHBOARD_EMPTY_BODY),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onPrimaryContainer
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onOpenFlights,
                    modifier = Modifier.testTag("dashboard-empty-add-flight")
                ) {
                    Text(strings.text(UiTextWorld.DASHBOARD_OPEN_FLIGHTS))
                }
                OutlinedButton(
                    onClick = onOpenPlaces,
                    modifier = Modifier.testTag("dashboard-empty-open-places")
                ) {
                    Text(strings.text(UiTextWorld.DASHBOARD_OPEN_PLACES))
                }
            }
        }
    }
}
