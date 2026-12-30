package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoadTripListHeader(count: Int, sort: TripSort, strings: UiStrings, onSortChanged: (TripSort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun label(value: TripSort) = strings.text(when (value) {
        TripSort.ADDED -> UiTextWorld.ROAD_SORT_ADDED
        TripSort.TRIP_DATE -> UiTextWorld.ROAD_SORT_DATE
    })
    Column(Modifier.fillMaxWidth()) {
        io.tripventory.compose.autopilot.AutopilotTripsEntry(
            strings = strings,
            isWebPlatform = io.tripventory.compose.autovisit.AutoVisitRuntime.foregroundSource == null
        )
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiText.MY_TRIPS), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("road-trip-list-heading"))
            Text(count.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Box {
            TextButton(onClick = { open = true }, modifier = Modifier.testTag("road-trip-sort")
                .semantics { contentDescription = strings.text(UiTextWorld.EXPLORE_SORT) }) {
                Text(label(sort), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TripChevron(open)
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                DisableSelection {
                    TripSort.entries.forEach { option ->
                        DropdownMenuItem(text = { Text(label(option)) },
                            trailingIcon = { if (option == sort) Icon(Icons.Filled.Check, null) },
                            onClick = { open = false; onSortChanged(option) },
                            modifier = Modifier.testTag(if (option == TripSort.ADDED) "road-trip-sort-added" else "road-trip-sort-date"))
                    }
                }
            }
        }
    }
    }
}
