package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.GpxPreviewDto
import io.tripventory.shared.api.HistoricalCityStopRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import kotlinx.coroutines.launch

/**
 * Paste a GPX file, see which known cities lie at its start, its end and its long stays, and tap the ones that were really
 * visited. Only tapped cities become stops (the GPS points on their own never imply a visit), and nothing is saved before the
 * final button.
 */
@Composable
internal fun RoadTripGpxImportPanel(api: RoadTripApi, strings: UiStrings, onCreated: (tripId: String) -> Unit) {
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<GpxPreviewDto?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    // One slot per suggestion: the confirmed city id, or null while the user has not confirmed any.
    val chosen = remember { emptyList<String?>().toMutableStateList() }

    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().testTag("road-trip-gpx-import")) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextWorld.ROAD_GPX_IMPORT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextWorld.ROAD_GPX_IMPORT_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = text, onValueChange = { text = it; preview = null; message = null },
                modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 160.dp).testTag("road-trip-gpx-input"), maxLines = 6
            )
            Button(
                enabled = text.isNotBlank() && !busy,
                onClick = {
                    busy = true; message = null
                    scope.launch {
                        runCatching { api.previewGpx(text) }
                            .onSuccess { result -> preview = result; chosen.clear(); chosen.addAll(result.suggestions.map { null }) }
                            .onFailure { preview = null; message = strings.text(UiTextWorld.ROAD_GPX_ERROR) }
                        busy = false
                    }
                },
                modifier = Modifier.testTag("road-trip-gpx-preview")
            ) { Text(strings.text(UiTextWorld.ROAD_GPX_PREVIEW)) }

            preview?.let { result ->
                Text(strings.text(UiTextWorld.ROAD_GPX_POINTS, result.pointCount), style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("road-trip-gpx-points"))
                result.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(strings.text(UiTextWorld.ROAD_GPX_PICK), style = MaterialTheme.typography.bodyMedium)
                result.suggestions.forEachIndexed { index, suggestion ->
                    val label = when (suggestion.kind) {
                        "START" -> strings.text(UiTextWorld.ROAD_GPX_START)
                        "END" -> strings.text(UiTextWorld.ROAD_GPX_END)
                        else -> strings.text(UiTextWorld.ROAD_GPX_DWELL, suggestion.dwellMinutes ?: 0)
                    }
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (suggestion.candidateCities.isEmpty()) {
                        Text(strings.text(UiTextWorld.ROAD_GPX_NO_CITY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    suggestion.candidateCities.forEach { city ->
                        FilterChip(
                            selected = chosen.getOrNull(index) == city.geoEntityId,
                            onClick = { if (index < chosen.size) chosen[index] = if (chosen[index] == city.geoEntityId) null else city.geoEntityId },
                            label = { Text("${city.name} · ${strings.decimal(city.distanceKm, 1)} km") },
                            modifier = Modifier.testTag("road-trip-gpx-candidate-$index-${city.geoEntityId}")
                        )
                    }
                }
                Button(
                    enabled = !busy,
                    onClick = {
                        // Consecutive repeats (start and end in the same city) collapse to a single stop, in route order.
                        val stops = chosen.filterNotNull().fold(emptyList<String>()) { acc, id -> if (acc.lastOrNull() == id) acc else acc + id }
                        if (stops.isEmpty()) { message = strings.text(UiTextWorld.ROAD_GPX_NEED_CITY); return@Button }
                        busy = true; message = null
                        scope.launch {
                            runCatching {
                                api.createHistorical(HistoricalRoadTripRequestDto(
                                    // A GPX time is a UTC instant with no zone, so a calendar date would be a guess: the trip stays undated.
                                    cityStops = stops.map { HistoricalCityStopRequestDto(it) }
                                ))
                            }.onSuccess { onCreated(it.id) }.onFailure { message = it.message ?: strings.text(UiTextWorld.ROAD_GPX_ERROR) }
                            busy = false
                        }
                    },
                    modifier = Modifier.testTag("road-trip-gpx-create")
                ) { Text(strings.text(UiTextWorld.ROAD_GPX_CREATE)) }
            }
            message?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("road-trip-gpx-message")) }
        }
    }
}
