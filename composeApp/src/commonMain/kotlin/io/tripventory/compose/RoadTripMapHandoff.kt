package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.RoadTripCityStopDto

/** A deliberate handoff of the full short stop sequence, not a reconstruction of a driven track. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoadTripMapHandoff(stops: List<RoadTripCityStopDto>, strings: UiStrings) {
    if (io.tripventory.compose.LocalDemoPrivateActionsBlocked.current) return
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
    val focus = LocalFocusManager.current
    val triggerFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    var restoreFocus by remember(route) { mutableStateOf(false) }
    fun closeConfirmation() {
        focus.clearFocus(force = true)
        restoreFocus = true
        confirming = false
    }
    LaunchedEffect(confirming) {
        if (confirming) cancelFocus.requestFocus()
        else if (restoreFocus) {
            triggerFocus.requestFocus()
            restoreFocus = false
        }
    }

    TextButton(onClick = { failed = false; confirming = true },
        modifier = Modifier.focusRequester(triggerFocus).heightIn(min = 48.dp).testTag("road-trip-map-handoff")) {
        Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF))
    }
    if (failed) Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_FAILED), color = MaterialTheme.colorScheme.error)

    // Keep consent in the trip's existing layout: a separate dialog root can throw on
    // Wasm when a pointer tap restores focus into the scrolled trip detail underneath.
    if (confirming) Surface(
        modifier = Modifier.fillMaxWidth().testTag("road-trip-map-handoff-dialog")
            .onPreviewKeyEvent {
                if (it.key == Key.Escape && it.type == KeyEventType.KeyDown) {
                    closeConfirmation()
                    true
                } else false
            },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF), style = MaterialTheme.typography.titleMedium)
            Text(ordered.joinToString(" → ") { it.cityName })
            Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_NOTE), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = ::closeConfirmation,
                    modifier = Modifier.focusRequester(cancelFocus).heightIn(min = 48.dp).testTag("road-trip-map-handoff-cancel")) {
                    Text(strings.text(UiText.COMMON_CANCEL))
                }
                TextButton(onClick = {
                    closeConfirmation()
                    failed = runCatching { uriHandler.openUri(route) }.isFailure
                }, modifier = Modifier.heightIn(min = 48.dp).testTag("road-trip-map-handoff-confirm")) {
                    Text(strings.text(UiTextWorld.ROAD_MAP_HANDOFF_CONTINUE))
                }
            }
        }
    }
}
