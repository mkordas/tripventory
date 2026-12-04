package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightPeriodStatisticsDto
import io.tripventory.shared.api.FlightStatisticsDto
import io.tripventory.shared.domain.FlightStatisticsDisplayState
import io.tripventory.shared.domain.FlightStatisticsUiState

@Composable
internal fun FlightStatisticsCard(
    uiState: FlightStatisticsUiState,
    strings: UiStrings,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showMethodology by remember { mutableStateOf(false) }

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
        modifier = modifier.fillMaxWidth().testTag("flight-stats-card")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.text(UiText.FLIGHT_STATS_TITLE),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold
                )
                if (uiState.loading && uiState.statistics != null) {
                    CircularProgressIndicator()
                }
            }

            when (uiState.displayState) {
                FlightStatisticsDisplayState.LOADING -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.testTag("flight-stats-loading")
                    ) {
                        CircularProgressIndicator()
                        Text(strings.text(UiText.FLIGHT_STATS_LOADING), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                FlightStatisticsDisplayState.ERROR_NO_CACHE -> {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.testTag("flight-stats-error")
                    ) {
                        Text(
                            text = uiState.errorMessage ?: strings.text(UiText.FLIGHT_STATS_ERROR),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium
                        )
                        OutlinedButton(
                            onClick = onRetry,
                            modifier = Modifier.testTag("flight-stats-retry")
                        ) {
                            Text(strings.text(UiText.FLIGHT_STATS_RETRY))
                        }
                    }
                }

                FlightStatisticsDisplayState.EMPTY -> {
                    Text(
                        text = strings.text(UiText.FLIGHT_STATS_EMPTY),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("flight-stats-empty")
                    )
                    uiState.statistics?.let { stats ->
                        MethodologySection(
                            stats = stats,
                            strings = strings,
                            expanded = showMethodology,
                            onToggle = { showMethodology = !showMethodology }
                        )
                    }
                }

                FlightStatisticsDisplayState.READY,
                FlightStatisticsDisplayState.PARTIAL,
                FlightStatisticsDisplayState.READY_WITH_REFRESH_ERROR,
                FlightStatisticsDisplayState.PARTIAL_WITH_REFRESH_ERROR -> {
                    val stats = uiState.statistics ?: return@Column

                    if (uiState.errorMessage != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth().testTag("flight-stats-refresh-error"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = strings.text(UiText.FLIGHT_STATS_REFRESH_ERROR),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = onRetry,
                                modifier = Modifier.testTag("flight-stats-retry")
                            ) {
                                Text(strings.text(UiText.FLIGHT_STATS_RETRY))
                            }
                        }
                    }

                    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                        val sideBySide = maxWidth >= 460.dp
                        if (sideBySide) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                DistanceMetricTile(
                                    title = strings.text(UiText.FLIGHT_STATS_CURRENT_YEAR, stats.referenceYear),
                                    period = stats.currentYear,
                                    strings = strings,
                                    modifier = Modifier.weight(1f).testTag("flight-stats-current-year")
                                )
                                DistanceMetricTile(
                                    title = strings.text(UiText.FLIGHT_STATS_ALL_TIME),
                                    period = stats.allTime,
                                    strings = strings,
                                    modifier = Modifier.weight(1f).testTag("flight-stats-all-time")
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                DistanceMetricTile(
                                    title = strings.text(UiText.FLIGHT_STATS_CURRENT_YEAR, stats.referenceYear),
                                    period = stats.currentYear,
                                    strings = strings,
                                    modifier = Modifier.fillMaxWidth().testTag("flight-stats-current-year")
                                )
                                DistanceMetricTile(
                                    title = strings.text(UiText.FLIGHT_STATS_ALL_TIME),
                                    period = stats.allTime,
                                    strings = strings,
                                    modifier = Modifier.fillMaxWidth().testTag("flight-stats-all-time")
                                )
                            }
                        }
                    }

                    val allTime = stats.allTime
                    val missingTotal = allTime.flownSegmentsMissingCoordinates +
                        allTime.plannedSegmentsMissingCoordinates +
                        allTime.unconfirmedSegmentsMissingCoordinates
                    if (missingTotal > 0) {
                        Text(
                            text = strings.text(UiText.FLIGHT_STATS_PARTIAL_NOTE, missingTotal),
                            color = MaterialTheme.colorScheme.tertiary,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.testTag("flight-stats-partial-note")
                        )
                    }

                    if (allTime.plannedFlightCount > 0 || allTime.unconfirmedFlightCount > 0 || allTime.cancelledFlightCount > 0) {
                        HorizontalDivider()
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (allTime.plannedFlightCount > 0) {
                                Text(
                                    text = strings.text(
                                        UiText.FLIGHT_STATS_PLANNED_LINE,
                                        allTime.plannedFlightCount,
                                        strings.decimal(allTime.plannedDistanceKm, 1)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("flight-stats-planned")
                                )
                            }
                            if (allTime.unconfirmedFlightCount > 0) {
                                Text(
                                    text = strings.text(
                                        UiText.FLIGHT_STATS_UNCONFIRMED_LINE,
                                        allTime.unconfirmedFlightCount,
                                        strings.decimal(allTime.unconfirmedDistanceKm, 1)
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("flight-stats-unconfirmed")
                                )
                            }
                            if (allTime.cancelledFlightCount > 0) {
                                Text(
                                    text = strings.text(
                                        UiText.FLIGHT_STATS_CANCELLED_LINE,
                                        allTime.cancelledFlightCount
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    modifier = Modifier.testTag("flight-stats-cancelled")
                                )
                            }
                        }
                    }

                    MethodologySection(
                        stats = stats,
                        strings = strings,
                        expanded = showMethodology,
                        onToggle = { showMethodology = !showMethodology }
                    )
                }
            }
        }
    }
}

@Composable
private fun DistanceMetricTile(
    title: String,
    period: FlightPeriodStatisticsDto,
    strings: UiStrings,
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
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = strings.text(UiText.FLIGHT_STATS_KM_VALUE, strings.decimal(period.flownDistanceKm, 1)),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = strings.text(UiText.FLIGHT_STATS_COMPLETED_SUMMARY, period.completedFlightCount),
                style = MaterialTheme.typography.bodySmall
            )
            if (period.divertedFlightCount > 0) {
                Text(
                    text = strings.text(UiText.FLIGHT_STATS_DIVERTED_NOTE, period.divertedFlightCount),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun MethodologySection(
    stats: FlightStatisticsDto,
    strings: UiStrings,
    expanded: Boolean,
    onToggle: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(
            onClick = onToggle,
            modifier = Modifier.testTag("flight-stats-methodology-toggle")
        ) {
            Text(strings.text(UiText.FLIGHT_STATS_METHODOLOGY_TOGGLE))
        }
        if (expanded) {
            Text(
                text = strings.text(
                    UiText.FLIGHT_STATS_METHODOLOGY_DETAIL,
                    stats.referenceYear,
                    stats.timeZoneId
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("flight-stats-methodology-detail")
            )
        }
    }
}
