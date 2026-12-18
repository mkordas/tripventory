package io.tripventory.compose

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripCityStopDto

/** A deliberate handoff of the full short stop sequence, not a reconstruction of a driven track. */
@Composable
internal fun RoadTripMapHandoff(stops: List<RoadTripCityStopDto>, strings: UiStrings) {
    val ordered = remember(stops) { stops.sortedBy { it.ordinal } }
    val route = remember(ordered) {
        if (ordered.distinctBy { it.ordinal }.size != ordered.size) null
        else {
            val coordinates = ordered.mapNotNull { stop ->
                val latitude = stop.latitude ?: return@mapNotNull null
                val longitude = stop.longitude ?: return@mapNotNull null
                latitude to longitude
            }
            if (coordinates.size == ordered.size) MapLinks.googleDrivingDirectionsUrl(coordinates) else null
        }
    } ?: return
    var confirming by remember(route) { mutableStateOf(false) }
    var failed by remember(route) { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current
    TextButton(onClick = { failed = false; confirming = true },
        modifier = Modifier.heightIn(min = 48.dp).testTag("road-trip-map-handoff")) {
        Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF))
    }
    if (failed) Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_FAILED), color = MaterialTheme.colorScheme.error)
    if (confirming) AlertDialog(
        onDismissRequest = { confirming = false },
        modifier = Modifier.testTag("road-trip-map-handoff-dialog"),
        title = { Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF)) },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(ordered.joinToString(" → ") { it.cityName })
                Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_NOTE))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                confirming = false
                failed = runCatching { uriHandler.openUri(route) }.isFailure
            }, modifier = Modifier.testTag("road-trip-map-handoff-confirm")) {
                Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_CONTINUE))
            }
        },
        dismissButton = {
            TextButton(onClick = { confirming = false }, modifier = Modifier.testTag("road-trip-map-handoff-cancel")) {
                Text(strings.text(UiText.COMMON_CANCEL))
            }
        },
    )
}
