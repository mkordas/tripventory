package io.tripventory.compose.explore.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.offline.airports.AirportSearchIndex
import kotlin.math.ceil

internal object OfflineRegionText {
    const val TITLE = "explore.offline_title"
    const val INTRO = "explore.offline_intro"
    const val USAGE = "explore.offline_usage"
    const val TRIPS = "explore.offline_trips"
    const val TRIPS_HINT = "explore.offline_trips_hint"
    const val TRIPS_NONE = "explore.offline_trips_none"
    const val TRIP_DATE = "explore.offline_trip_date"
    const val SEARCH = "explore.offline_search"
    const val NO_MATCH = "explore.offline_no_match"
    const val HERE = "explore.offline_here"
    const val SAVED = "explore.offline_saved"
    const val ALL = "explore.offline_all"
    const val DOWNLOAD = "explore.offline_download"
    const val REMOVE = "explore.offline_remove"
    const val SIZE = "explore.offline_size"
    const val STREETS = "explore.offline_streets"
    const val STREETS_ALL = "explore.offline_streets_all"
    const val PROGRESS = "explore.offline_progress"
    const val QUEUED = "explore.offline_queued"
    const val WIFI = "explore.offline_wifi"
    const val READY = "explore.offline_ready"
    const val PAUSED = "explore.offline_paused"
    const val DAMAGED = "explore.offline_damaged"
    const val INTERRUPTED = "explore.offline_interrupted"
    const val RELAY_PAUSED = "explore.offline_relay_paused"
    const val STORAGE_FULL = "explore.offline_storage_full"
    const val NOT_PERMITTED = "explore.offline_not_permitted"
    const val RELOAD_REQUIRED = "explore.offline_reload_required"
    const val CHOICE_UNCONFIRMED = "explore.offline_choice_unconfirmed"
    const val CHOICE_CONFIRM_OFF = "explore.offline_choice_confirm_off"
    const val RESUME = "explore.offline_resume"
    const val REPAIR = "explore.offline_repair"
}

/** Rounded up, so a small map never reads as 0 MB and a limit is never understated. */
internal fun wholeMegabytes(bytes: Long): Long = ceil(bytes / (1024.0 * 1024.0)).toLong()

internal fun OfflineDownload.percent(): Int = if (total <= 0) 0 else (done * 100L / total).toInt().coerceIn(0, 100)

/** Opens the country list from the map card. Absent while no reviewed source allows saved maps. */
@Composable
internal fun OfflineRegionsEntry(
    regions: OfflineRegions?,
    camera: MapCameraState,
    territoryOptions: AtlasTerritoryOptions,
    modifier: Modifier = Modifier,
    onDialogVisibilityChanged: (Boolean) -> Unit = {},
) {
    val strings = LocalUiStrings.current
    if (LocalOfflineRegionAccount.current != null &&
        (OfflineRegionsRuntime.reloadRequired || regions?.epochReloadRequired == true)) {
        // Do not show any previous account/country details or offer a destructive retry.
        Surface(
            color = MaterialTheme.colorScheme.errorContainer,
            shape = RoundedCornerShape(12.dp),
            modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        ) {
            Text(
                strings.text(OfflineRegionText.RELOAD_REQUIRED),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.padding(12.dp).testTag("offline-regions-reload-required")
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        return
    }
    if (regions == null || regions.source() == null && regions.regions.isEmpty()) return
    var open by remember(regions) { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val latestVisibility by rememberUpdatedState(onDialogVisibilityChanged)
    DisposableEffect(regions) {
        onDispose { if (open) latestVisibility(false) }
    }
    val percent = regions.download?.percent()
    TextButton(
        onClick = {
            focus.clearFocus(force = true)
            open = true
            latestVisibility(true)
        },
        modifier = modifier.heightIn(min = 48.dp).testTag("offline-regions-open"),
    ) {
        DisableSelection {
            Icon(TripventoryIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                listOfNotNull(strings.text(OfflineRegionText.TITLE), percent?.let { "$it%" }).joinToString(" · "),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
    if (open) {
        // Country files exist for whole countries only, so the parts of a divided one are not looked up.
        val here = remember {
            WorldMapData.countryAt(camera.center.lon, camera.center.lat,
                includeDisputedOverlays = territoryOptions.includeDisputedOverlays)
        }
        OfflineMapsDialog(regions, here, onClose = {
            open = false
            latestVisibility(false)
        })
    }
}

@Composable
private fun OfflineMapsDialog(regions: OfflineRegions, here: String?, onClose: () -> Unit) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val close = { focus.clearFocus(force = true); onClose() }
    LaunchedEffect(regions) {
        regions.purge()
        regions.check()
    }
    // The popup has its own root, so its labels must stay out of the app's text selection.
    DisableSelection {
        Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
            Box(
                Modifier.fillMaxSize()
                    .onPreviewKeyEvent { if (it.type == KeyEventType.KeyDown && it.key == Key.Escape) { close(); true } else false }
                    // Not clickable(): that would merge the whole panel into one element for screen readers.
                    .pointerInput(Unit) { detectTapGestures { close() } }
                    .padding(horizontal = 12.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 16.dp,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    // Swallows taps, so touching the panel itself never closes it.
                    modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().fillMaxHeight()
                        .pointerInput(Unit) { detectTapGestures { } }
                        .testTag("offline-regions"),
                ) {
                    Column {
                        Row(
                            Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(strings.text(OfflineRegionText.TITLE), style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold, modifier = Modifier.semantics { heading() })
                                Text(strings.text(OfflineRegionText.INTRO), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            IconButton(onClick = close, modifier = Modifier.size(48.dp).testTag("offline-regions-close")) {
                                Icon(Icons.Default.Close, contentDescription = strings.text(EarthLayerText.CLOSE))
                            }
                        }
                        Countries(regions, here)
                    }
                }
            }
        }
    }
}

@Composable
private fun Countries(regions: OfflineRegions, here: String?) {
    val strings = LocalUiStrings.current
    var query by remember { mutableStateOf("") }
    val packs = regions.packs()
    val outlines by produceState(emptyMap<String, List<WorldMapRing>>()) {
        value = runCatching { WorldMapData.ensureLoaded() }.getOrDefault(emptyList()).groupBy { it.countryKey }
    }
    val names by produceState(emptyMap<String, String>(), strings.language, packs) {
        runCatching { TerritoryNames.ensureLoaded(strings.language) }
        value = (packs.keys + regions.regions.map { it.territoryKey }).associateWith { TerritoryNames.nameFor(it, strings.language) }
    }
    val sorted = remember(names) { names.keys.sortedBy { AirportSearchIndex.foldForSearch(names.getValue(it)) } }
    val saved = regions.regions.map { it.territoryKey }.toSet()
    val active = saved + regions.queued + listOfNotNull(regions.download?.key)
    // Listed in the card of upcoming flights already.
    val trips = regions.trips.map { it.key }.filter { it in packs }.toSet()
    val wanted = AirportSearchIndex.foldForSearch(query.trim())
    LazyColumn(
        Modifier.fillMaxSize().testTag("offline-regions-list"),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fun LazyListScope.rows(tag: String, title: String, keys: List<String>) {
            if (keys.isEmpty()) return
            item(key = "$tag-title") { SectionTitle(title) }
            items(keys, key = { "$tag-$it" }) { key ->
                OfflineCountryRow(regions, key, names[key] ?: key, outlines[key].orEmpty())
            }
        }
        item(key = "storage") { StorageBar(regions) }
        item(key = "trips") { TripsCard(regions, names, outlines) }
        item(key = "search") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(strings.text(OfflineRegionText.SEARCH)) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    .semantics { contentDescription = strings.text(OfflineRegionText.SEARCH) }.testTag("offline-regions-search"),
            )
        }
        if (wanted.isEmpty()) {
            rows("saved", strings.text(OfflineRegionText.SAVED), sorted.filter { it in active && it !in trips })
            rows("here", strings.text(OfflineRegionText.HERE), listOfNotNull(here).filter { it in packs && it !in active && it !in trips })
            rows("all", strings.text(OfflineRegionText.ALL), sorted.filter { it !in active && it !in trips && it != here })
        } else {
            val found = sorted.filter { wanted in AirportSearchIndex.foldForSearch(names.getValue(it)) }
            rows("found", strings.text(OfflineRegionText.ALL), found)
            if (found.isEmpty()) item(key = "none") {
                Text(strings.text(OfflineRegionText.NO_MATCH), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(8.dp).testTag("offline-regions-none"))
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) = Text(
    text,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = 4.dp, top = 12.dp).semantics { heading() },
)

@Composable
private fun StorageBar(regions: OfflineRegions) {
    val strings = LocalUiStrings.current
    val used = (regions.usedBytes.toFloat() / regions.totalLimit).coerceIn(0f, 1f)
    Column(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(Modifier.fillMaxWidth().heightIn(min = 6.dp).clip(RoundedCornerShape(50)).background(MaterialTheme.colorScheme.surfaceContainerHighest)) {
            if (used > 0f) Box(
                Modifier.fillMaxWidth(used.coerceAtLeast(0.01f)).heightIn(min = 6.dp).clip(RoundedCornerShape(50))
                    .background(TripventorySemanticColors.success),
            )
        }
        Text(
            strings.text(OfflineRegionText.USAGE, strings.integer(if (regions.usedBytes == 0L) 0 else wholeMegabytes(regions.usedBytes)),
                strings.integer(wholeMegabytes(regions.totalLimit))),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("offline-regions-usage"),
        )
    }
}

/** Countries of upcoming flights and the switch that downloads them without asking each time. */
@Composable
private fun TripsCard(regions: OfflineRegions, names: Map<String, String>, outlines: Map<String, List<WorldMapRing>>) {
    val strings = LocalUiStrings.current
    val packs = regions.packs()
    val trips = regions.trips.filter { it.key in packs }
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).testTag("offline-trips")) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).toggleable(regions.automatic, role = Role.Switch, onValueChange = regions::automatic)
                    .testTag("offline-trips-automatic"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(TripventoryIcons.Flight, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text(strings.text(OfflineRegionText.TRIPS), style = MaterialTheme.typography.titleMedium)
                    Text(strings.text(OfflineRegionText.TRIPS_HINT), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = regions.automatic, onCheckedChange = null)
            }
            if (regions.choicePersistenceFailed) {
                Text(strings.text(OfflineRegionText.CHOICE_UNCONFIRMED),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("offline-choice-unconfirmed"))
                // Recovery can confirm OFF without briefly enabling any network work.
                TextButton(onClick = { regions.automatic(false) },
                    modifier = Modifier.testTag("offline-choice-confirm-off")) {
                    Text(strings.text(OfflineRegionText.CHOICE_CONFIRM_OFF))
                }
            }
            if (trips.isEmpty()) {
                Text(strings.text(OfflineRegionText.TRIPS_NONE), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            for (trip in trips) OfflineTripRow(regions, trip, names[trip.key] ?: trip.key, outlines[trip.key].orEmpty())
        }
    }
}
