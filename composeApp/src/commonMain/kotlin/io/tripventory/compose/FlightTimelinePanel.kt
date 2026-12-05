package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightTimeDto
import io.tripventory.shared.api.FlightTimelineEntryDto
import io.tripventory.shared.api.FlightTimelineProvenanceDto
import io.tripventory.shared.domain.FlightLifecycleStatus
import io.tripventory.shared.domain.FlightTimelineFilter
import io.tripventory.shared.domain.FlightTimelineUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FlightTimelinePanel(
    uiState: FlightTimelineUiState,
    strings: UiStrings,
    onFilterChanged: (FlightTimelineFilter) -> Unit,
    onClearFilters: () -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth().testTag("flight-timeline-section"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            strings.text(UiText.FLIGHT_TIMELINE_TITLE),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.semantics { heading() }
        )
        Text(
            strings.text(UiText.FLIGHT_TIMELINE_SUBTITLE),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        FlightTimelineFilterBar(
            uiState = uiState,
            strings = strings,
            onFilterChanged = onFilterChanged,
            onClearFilters = onClearFilters
        )

        if (uiState.loading && uiState.items.isEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator()
                Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodyMedium)
            }
        }

        uiState.errorMessage?.let { error ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        error.ifBlank { strings.text(UiText.FLIGHT_TIMELINE_ERROR) },
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    TextButton(onClick = onRetry) {
                        Text(strings.text(UiText.FLIGHT_STATS_RETRY))
                    }
                }
            }
        }

        if (!uiState.loading && uiState.errorMessage == null && uiState.groups.isEmpty()) {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = if (uiState.filter.hasActiveFilters) {
                        strings.text(UiText.FLIGHT_TIMELINE_EMPTY_FILTERED)
                    } else {
                        strings.text(UiText.FLIGHT_TIMELINE_EMPTY)
                    },
                    modifier = Modifier.padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        uiState.groups.forEach { group ->
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = strings.date(group.dateIso),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 4.dp).semantics { heading() }
                )
                group.flights.forEach { entry ->
                    FlightTimelineEntryCard(entry = entry, strings = strings)
                }
            }
        }

        if (uiState.items.isNotEmpty()) {
            Text(
                text = strings.text(
                    UiText.FLIGHT_TIMELINE_COUNT_SUMMARY,
                    uiState.items.size,
                    uiState.totalCount
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (uiState.hasNext) {
            OutlinedButton(
                onClick = onLoadMore,
                enabled = !uiState.loadingMore && !uiState.loading,
                modifier = Modifier.fillMaxWidth().testTag("flight-timeline-load-more")
            ) {
                if (uiState.loadingMore) {
                    CircularProgressIndicator()
                } else {
                    Text(strings.text(UiText.FLIGHT_TIMELINE_LOAD_MORE))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightTimelineFilterBar(
    uiState: FlightTimelineUiState,
    strings: UiStrings,
    onFilterChanged: (FlightTimelineFilter) -> Unit,
    onClearFilters: () -> Unit
) {
    val filter = uiState.filter
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TimelineFilterDropdown(
            label = strings.text(UiText.FLIGHT_TIMELINE_FILTER_YEAR),
            selectedLabel = filter.year?.toString() ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL),
            selected = filter.year != null,
            options = listOf<Int?>(null) + uiState.availableYears,
            optionLabel = { it?.toString() ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL) },
            testTag = "timeline-filter-year",
            onSelect = { year -> onFilterChanged(filter.copy(year = year)) }
        )

        TimelineFilterDropdown(
            label = strings.text(UiText.FLIGHT_TIMELINE_FILTER_AIRLINE),
            selectedLabel = filter.airline ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL),
            selected = filter.airline != null,
            options = listOf<String?>(null) + uiState.availableAirlines,
            optionLabel = { it ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL) },
            testTag = "timeline-filter-airline",
            onSelect = { airline -> onFilterChanged(filter.copy(airline = airline)) }
        )

        TimelineFilterDropdown(
            label = strings.text(UiText.FLIGHT_TIMELINE_FILTER_AIRPORT),
            selectedLabel = filter.airport ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL),
            selected = filter.airport != null,
            options = listOf<String?>(null) + uiState.availableAirports,
            optionLabel = { it ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL) },
            testTag = "timeline-filter-airport",
            onSelect = { airport -> onFilterChanged(filter.copy(airport = airport)) }
        )

        TimelineFilterDropdown(
            label = strings.text(UiText.FLIGHT_TIMELINE_FILTER_STATUS),
            selectedLabel = filter.status?.let { localizedFlightStatus(strings, it.name) }
                ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL),
            selected = filter.status != null,
            options = listOf<FlightLifecycleStatus?>(null) + FlightLifecycleStatus.entries,
            optionLabel = { status ->
                status?.let { localizedFlightStatus(strings, it.name) }
                    ?: strings.text(UiText.FLIGHT_TIMELINE_FILTER_ALL)
            },
            testTag = "timeline-filter-status",
            onSelect = { status -> onFilterChanged(filter.copy(status = status)) }
        )

        if (filter.hasActiveFilters) {
            TextButton(
                onClick = onClearFilters,
                modifier = Modifier.testTag("timeline-filter-clear")
            ) {
                Text(strings.text(UiText.FLIGHT_TIMELINE_CLEAR_FILTERS))
            }
        }
    }
}

@Composable
private fun <T> TimelineFilterDropdown(
    label: String,
    selectedLabel: String,
    selected: Boolean,
    options: List<T>,
    optionLabel: (T) -> String,
    testTag: String,
    onSelect: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected,
            onClick = { expanded = true },
            label = { Text("$label: $selectedLabel") },
            modifier = Modifier.testTag(testTag)
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}

@Composable
private fun FlightTimelineEntryCard(
    entry: FlightTimelineEntryDto,
    strings: UiStrings
) {
    Card(
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().testTag("timeline-flight-${entry.id}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    val carriers = listOfNotNull(entry.marketingCarrierCode, entry.operatingCarrierCode)
                        .distinct()
                        .joinToString(" / ")
                    Text(
                        text = if (carriers.isNotEmpty()) "${entry.flightNumber} · $carriers" else entry.flightNumber,
                        fontWeight = FontWeight.SemiBold,
                        style = MaterialTheme.typography.titleMedium
                    )
                    Text(
                        text = "${entry.originIata} → ${entry.destinationIata}",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    entry.actualDestinationIata?.takeIf { it != entry.destinationIata }?.let { diverted ->
                        Text(
                            text = strings.text(UiText.FLIGHT_TIMELINE_DIVERTED_TO, diverted),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.secondaryContainer
                ) {
                    Text(
                        text = localizedFlightStatus(strings, entry.status),
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            Text(
                text = "${strings.text(UiText.FLIGHT_TIMELINE_SCHEDULED_LABEL)}: ${formatFlightTime(entry.scheduledDeparture, strings)} → ${formatFlightTime(entry.scheduledArrival, strings)}",
                style = MaterialTheme.typography.bodySmall
            )

            if (entry.actualDeparture != null || entry.actualArrival != null) {
                val depText = entry.actualDeparture?.let { formatFlightTime(it, strings) } ?: "—"
                val arrText = entry.actualArrival?.let { formatFlightTime(it, strings) } ?: "—"
                Text(
                    text = "${strings.text(UiText.FLIGHT_TIMELINE_ACTUAL_LABEL)}: $depText → $arrText",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }

            Text(
                text = formatProvenanceSummary(entry.provenance, strings),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun formatFlightTime(time: FlightTimeDto, strings: UiStrings): String =
    "${strings.dateTime(time.localDateTime)} (${time.timeZoneId}, ${time.utcOffset})"

private fun formatProvenanceSummary(provenance: FlightTimelineProvenanceDto, strings: UiStrings): String {
    val schedulePart = strings.text(UiText.FLIGHT_TIMELINE_PROVENANCE_SCHEDULE, provenance.scheduleSource)
    val actualSources = listOfNotNull(
        provenance.actualDepartureSource,
        provenance.actualArrivalSource,
        provenance.actualDestinationSource,
        provenance.aircraftSource
    ).distinct()
    return if (actualSources.isEmpty()) {
        schedulePart
    } else {
        "$schedulePart · ${strings.text(UiText.FLIGHT_TIMELINE_PROVENANCE_ACTUAL, actualSources.joinToString(", "))}"
    }
}
