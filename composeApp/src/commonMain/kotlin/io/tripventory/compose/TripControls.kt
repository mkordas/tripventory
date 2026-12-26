package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.ActionPill

@Composable
internal fun TripPrimaryAction(label: String, icon: ImageVector, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    // The Explore pill has a fixed visual height. Let the label wrap at larger text scales.
    if (LocalDensity.current.fontScale > 1.2f) {
        Button(onClick, modifier.heightIn(min = 48.dp), enabled = enabled) { Text(label) }
    } else {
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            ActionPill(label, filled = true, onClick, modifier, icon, enabled, solid = true)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripToolbar(strings: UiStrings, primaryAction: @Composable () -> Unit,
                         openJournal: () -> Unit, importFile: () -> Unit, enabled: Boolean) {
    val compact = compactTripLayout()
    val linkWidth = if (LocalDensity.current.fontScale > 1.2f) Modifier.fillMaxWidth() else Modifier
    FlowRow(Modifier.fillMaxWidth().testTag("road-trip-gpx-import"),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 12.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        primaryAction()
        @Composable
        fun link(art: TripArt, label: String, full: String, tag: String, active: Boolean, action: () -> Unit) {
            TextButton(onClick = action, enabled = active, contentPadding = PaddingValues(horizontal = 8.dp),
                modifier = linkWidth.heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = full }) {
                TripGlyph(art)
                Text(if (compact) label else full, linkWidth.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (active) 1f else 0.5f))
            }
        }
        link(TripArt.Journal, strings.text(UiTextWorld.ROAD_LOG_SHORT), strings.text(UiTextWorld.LOGBOOK_TITLE),
            "open-logbook", true, openJournal)
        link(TripArt.Import, "GPX", strings.text(UiTextWorld.ROAD_GPX_IMPORT_TITLE),
            "road-trip-gpx-pick-file", enabled, importFile)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TripTimeOptions(strings: UiStrings, hasTimes: Boolean, fields: @Composable () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
        itemVerticalAlignment = Alignment.CenterVertically) {
        if (hasTimes || expanded) {
            Icon(TripventoryIcons.Schedule, strings.text(UiTextWorld.ROAD_TIMES_OPTIONAL),
                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            fields()
        } else {
            TextButton(onClick = { expanded = true }, modifier = Modifier.testTag("road-trip-add-times")) {
                Icon(TripventoryIcons.Schedule, null, Modifier.size(16.dp))
                Text(strings.text(UiTextWorld.ROAD_TIMES_OPTIONAL), Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
internal fun TripMoreMenu(tag: String, subject: String, items: @Composable ColumnScope.(dismiss: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val more = LocalUiStrings.current.text(UiTextWorld.ROAD_MORE)
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(tag)) {
            Icon(Icons.Filled.MoreVert, "$more · $subject", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            val scope = this
            DisableSelection { scope.items { open = false } }
        }
    }
}

@Composable
internal fun TripStopRow(stop: RoadTripDraftStop, index: Int, last: Int, leg: Double?, strings: UiStrings,
                         toggleTransit: () -> Unit, move: (Int) -> Unit, remove: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        TripStopLabel(stop.place, index, leg, strings, Modifier.weight(1f), stop.transit)
        TripMoreMenu("road-trip-stop-options-$index", stop.place.name) { close ->
            DropdownMenuItem(text = { Text(strings.text(UiTextWorld.STOP_TRANSIT)) },
                trailingIcon = { if (stop.transit) Icon(Icons.Filled.Check, null) },
                onClick = { close(); toggleTransit() },
                modifier = Modifier.testTag("road-trip-stop-transit").semantics {
                    contentDescription = strings.text(UiTextWorld.STOP_TRANSIT_DESC, stop.place.name)
                })
            if (index > 0) DropdownMenuItem(text = { Text(strings.text(UiText.MOVE_STOP_UP)) },
                leadingIcon = { Icon(Icons.Filled.KeyboardArrowUp, null) },
                onClick = { close(); move(index - 1) }, modifier = Modifier.testTag("road-trip-stop-up"))
            if (index < last) DropdownMenuItem(text = { Text(strings.text(UiText.MOVE_STOP_DOWN)) },
                leadingIcon = { Icon(Icons.Filled.KeyboardArrowDown, null) },
                onClick = { close(); move(index + 1) }, modifier = Modifier.testTag("road-trip-stop-down"))
            DropdownMenuItem(text = { Text(strings.text(UiText.REMOVE)) }, leadingIcon = { TripGlyph(TripArt.Bin) },
                onClick = { close(); remove() }, modifier = Modifier.testTag("road-trip-stop-remove"))
        }
    }
}
