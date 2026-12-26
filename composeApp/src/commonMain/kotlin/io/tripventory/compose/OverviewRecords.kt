package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue

@Composable
internal fun OverviewRecords(
    expanded: Boolean,
    onToggle: () -> Unit,
    existing: Set<String>,
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    aircraftTypeApi: AircraftTypeApi?,
    travelDataApi: TravelDataApi,
    roadTripApi: RoadTripApi,
    strings: UiStrings,
    refreshKey: Any?,
    onOpenEntity: (AppRoute.EntityCard) -> Unit,
) {
    val entry = remember { FocusRequester() }
    var first by remember { mutableStateOf<FocusRequester?>(null) }
    var focused by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().testTag("overview-records")) {
        TextButton(
            onClick = onToggle,
            modifier = Modifier.fillMaxWidth().focusRequester(entry)
                .focusProperties { if (expanded) first?.let { next = it } }
                .onFocusChanged { focused = it.isFocused }
                .testTag(if (focused) "overview-records-focused" else "overview-records-action"),
        ) {
            Icon(StatIcons.EmojiEvents, null, tint = MaterialTheme.colorScheme.tertiary)
            Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                Text(strings.text(UiTextAviation.RECORDS_TITLE), style = MaterialTheme.typography.titleSmall)
                Text(strings.text(UiTextWorld.OVERVIEW_STATS_ALL_TIME), style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null)
        }
    }
    if (expanded) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PersonalRecordsCard(
                catalogue, readCache, outbox, aircraftTypeApi, strings, refreshKey, travelDataApi, roadTripApi,
                onOpenEntity = onOpenEntity, existing = existing, entryFocusRequester = entry,
                onFirstRecordFocusChanged = { first = it },
            )
            AirportInsights(catalogue, readCache, outbox, strings, refreshKey, aircraftTypeApi)
        }
    }
}
