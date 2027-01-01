package io.tripventory.compose.founder

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiTextFounder
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.shared.api.FounderStopDto
import io.tripventory.shared.api.FounderStopInputDto
import io.tripventory.shared.api.FounderSubjectDto
import io.tripventory.shared.api.FounderSubjectKind
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SaveFounderStopsRequestDto
import kotlinx.coroutines.delay

/** Manual order for a collection; order and day for a journey. Visitors keep seeing the last published list. */
@Composable
internal fun FounderStopsEditor(founder: FounderScope, subject: FounderSubjectDto, places: TravelDataApi, onChange: (FounderSubjectDto) -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val action = rememberFounderAction(subject.id)
    val journey = subject.kind == FounderSubjectKind.JOURNEY.name
    val saved = subject.draftStops.ifEmpty { subject.publishedStops }
    var stops by remember(subject.id, saved) { mutableStateOf(saved) }
    var query by remember(subject.id) { mutableStateOf("") }
    var found by remember(subject.id) { mutableStateOf(emptyList<PlaceDto>()) }
    LaunchedEffect(query) {
        found = emptyList()
        if (query.trim().length < 2) return@LaunchedEffect
        delay(250)
        found = cancellableRunCatching { places.searchPlaces(query.trim()) }.getOrDefault(emptyList()).filter { it.entityType in STOP_TYPES }.take(8)
    }
    // Days stay in order: a stop never leaves its neighbours' range.
    fun moveDay(index: Int, by: Int) {
        val day = ((stops[index].day ?: 1) + by).coerceIn(stops.getOrNull(index - 1)?.day ?: 1, stops.getOrNull(index + 1)?.day ?: 366)
        stops = stops.mapIndexed { i, stop -> if (i == index) stop.copy(day = day) else stop }
    }
    FounderGroup(strings.text(UiTextFounder.STOPS_TITLE), "founder-stops-editor") {
        stops.forEachIndexed { index, stop ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${index + 1}. ${stop.name}", Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                if (journey) {
                    DayButton("−", strings.text(UiTextFounder.STOPS_EARLIER, stop.name)) { moveDay(index, -1) }
                    Text(strings.text(UiTextFounder.DAY, (stop.day ?: 1).toString()), style = MaterialTheme.typography.labelLarge)
                    DayButton("+", strings.text(UiTextFounder.STOPS_LATER, stop.name)) { moveDay(index, 1) }
                }
                IconButton(enabled = index > 0, modifier = Modifier.size(48.dp), onClick = {
                    focus.clearFocus(force = true)
                    val days = stops.map { it.day }
                    val moved = stops.toMutableList().apply { add(index - 1, removeAt(index)) }
                    stops = moved.mapIndexed { i, item -> item.copy(day = days[i]) }
                }) { Icon(Icons.Filled.KeyboardArrowUp, strings.text(UiTextFounder.STOPS_UP, stop.name)) }
                IconButton(modifier = Modifier.size(48.dp), onClick = { focus.clearFocus(force = true); stops = stops.filterIndexed { i, _ -> i != index } }) {
                    Icon(Icons.Filled.Close, strings.text(UiTextFounder.STOPS_REMOVE, stop.name))
                }
            }
        }
        OutlinedTextField(query, { query = it }, label = { Text(strings.text(UiTextFounder.STOPS_SEARCH)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("founder-stop-search"))
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            found.filter { place -> journey || stops.none { it.geoEntityId == place.geoEntityId } }.forEach { place ->
                TextButton(modifier = Modifier.heightIn(min = 48.dp), onClick = {
                    focus.clearFocus(force = true)
                    stops = stops + FounderStopDto(stops.size + 1, place.geoEntityId, place.entityType, place.name, if (journey) stops.lastOrNull()?.day ?: 1 else null)
                    query = ""
                }) { Text(listOfNotNull(place.name, place.countryName).joinToString(" · ")) }
            }
        }
        if (stops.map { it.geoEntityId to it.day } != saved.map { it.geoEntityId to it.day } && stops.isNotEmpty()) {
            Button(enabled = !action.busy, modifier = Modifier.heightIn(min = 48.dp).testTag("founder-stops-save"), onClick = {
                focus.clearFocus(force = true)
                val request = SaveFounderStopsRequestDto(stops.map { FounderStopInputDto(it.geoEntityId, it.day.takeIf { journey }) })
                action.run({ founder.api.saveStops(subject.id, request) }, onChange)
            }) { Text(strings.text(UiTextFounder.STOPS_SAVE)) }
        }
        action.error?.let { ErrorBanner(it) }
    }
}

private val STOP_TYPES = setOf("CITY", "AIRPORT", "ATTRACTION")

@Composable
private fun DayButton(symbol: String, description: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) { Text(symbol) }
}
