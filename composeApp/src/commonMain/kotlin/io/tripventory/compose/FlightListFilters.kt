package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.SavedFlightFilter
import io.tripventory.shared.domain.SavedFlightOption

internal data class FlightFilterOptions(
    val years: List<Int>,
    val airlines: List<String>,
    val origins: List<String>,
    val destinations: List<String>,
    val airports: List<String>,
    val statuses: List<String>,
    val aircraft: List<String>,
)

@Composable
internal fun rememberFlightFilterOptions(flights: List<SavedFlightOption>): FlightFilterOptions =
    remember(flights) {
        FlightFilterOptions(
            SavedFlightFilter.years(flights), SavedFlightFilter.airlines(flights),
            SavedFlightFilter.origins(flights), SavedFlightFilter.destinations(flights),
            SavedFlightFilter.airports(flights), SavedFlightFilter.statuses(flights), SavedFlightFilter.aircraft(flights),
        )
    }

@Composable
internal fun rememberFlightFilterCountries(
    airportIds: List<String>,
    airports: Map<String, AirportSnapshotEntryDto>,
): List<String> = remember(airportIds, airports) {
    airportIds.mapNotNull { airports[it]?.countryName }.distinct().sorted()
}

/**
 * Filters at the top of "My flights": free-text search plus year, airline, from, to, any airport, country, status and
 * aircraft. They narrow the flights already on the device, so they work offline and need no request.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightListFilterBar(
    flights: List<SavedFlightOption>,
    filter: SavedFlightFilter,
    airports: Map<String, AirportSnapshotEntryDto>,
    strings: UiStrings,
    onChange: (SavedFlightFilter) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val selectedCount = listOf(filter.year, filter.airline, filter.from, filter.to, filter.airport, filter.country, filter.status, filter.aircraft).count { it != null }
    val all = strings.text(UiTextAviation.FLIGHT_TIMELINE_FILTER_ALL)
    androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().testTag("flight-filters")) {
        val search: @Composable (Modifier) -> Unit = { modifier ->
            OutlinedTextField(
                shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
                value = filter.query,
                onValueChange = { onChange(filter.copy(query = it)) },
                label = { Text(strings.text(UiTextAviation.FLIGHT_FILTER_SEARCH)) },
                singleLine = true,
                modifier = modifier.testTag("flight-filter-search")
            )
        }
        val toggle: @Composable () -> Unit = {
            OutlinedButton(onClick = { focus.clearFocus(force = true); expanded = !expanded }, modifier = Modifier.testTag("flight-filter-toggle")) {
                val label = strings.text("flight.list.filters")
                Text(if (selectedCount == 0) label else "$label ($selectedCount)")
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            if (flightHistoryControlsInline(maxWidth.value, LocalDensity.current.fontScale)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    search(Modifier.weight(1f))
                    toggle()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    search(Modifier.fillMaxWidth())
                    toggle()
                }
            }
        }
        if (expanded) {
            val options = rememberFlightFilterOptions(flights)
            val countries = rememberFlightFilterCountries(options.airports, airports)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_TIMELINE_FILTER_YEAR), filter.year, options.years, all, "flight-filter-year") { onChange(filter.copy(year = it)) }
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_TIMELINE_FILTER_AIRLINE), filter.airline, options.airlines, all, "flight-filter-airline") { onChange(filter.copy(airline = it)) }
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_FILTER_FROM), filter.from, options.origins, all, "flight-filter-from") { onChange(filter.copy(from = it)) }
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_FILTER_TO), filter.to, options.destinations, all, "flight-filter-to") { onChange(filter.copy(to = it)) }
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_TIMELINE_FILTER_AIRPORT), filter.airport, options.airports, all, "flight-filter-airport") { onChange(filter.copy(airport = it)) }
                if (countries.isNotEmpty()) {
                    FilterDropdown(strings.text(UiTextAviation.FLIGHT_FILTER_COUNTRY), filter.country, countries, all, "flight-filter-country") { onChange(filter.copy(country = it)) }
                }
                FilterDropdown(strings.text(UiTextAviation.FLIGHT_TIMELINE_FILTER_STATUS), filter.status, options.statuses, all, "flight-filter-status", label = { localizedFlightStatus(strings, it) }) { onChange(filter.copy(status = it)) }
                if (options.aircraft.isNotEmpty()) {
                    FilterDropdown(strings.text(UiTextAviation.FLIGHT_FILTER_AIRCRAFT), filter.aircraft, options.aircraft, all, "flight-filter-aircraft") { onChange(filter.copy(aircraft = it)) }
                }
            }
        }
        if (filter.hasActiveFilters) {
            TextButton(onClick = { focus.clearFocus(force = true); onChange(SavedFlightFilter()) }, modifier = Modifier.testTag("flight-filter-clear")) {
                Text(strings.text(UiTextAviation.FLIGHT_TIMELINE_CLEAR_FILTERS))
            }
        }
    }
}

@Composable
private fun <T : Any> FilterDropdown(
    name: String,
    selected: T?,
    options: List<T>,
    allLabel: String,
    testTag: String,
    label: (T) -> String = { it.toString() },
    onSelect: (T?) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = selected != null,
            onClick = { expanded = true },
            label = { Text("$name: ${selected?.let(label) ?: allLabel}") },
            modifier = Modifier.testTag(testTag)
        )
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            androidx.compose.foundation.text.selection.DisableSelection {
                DropdownMenuItem(text = { Text(allLabel) }, onClick = { expanded = false; onSelect(null) })
                options.forEach { option ->
                    DropdownMenuItem(text = { Text(label(option)) }, onClick = { expanded = false; onSelect(option) })
                }
            }
        }
    }
}
