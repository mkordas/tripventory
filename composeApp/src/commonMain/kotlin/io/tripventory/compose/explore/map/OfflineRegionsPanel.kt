package io.tripventory.compose.explore.map

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.ceil
import kotlin.time.Instant

internal object OfflineRegionText {
    const val TITLE = "explore.offline_title"
    const val INTRO = "explore.offline_intro"
    const val SAVE_VIEW = "explore.offline_save_view"
    const val SAVE_COUNTRY = "explore.offline_save_country"
    const val COVERAGE = "explore.offline_coverage"
    const val ESTIMATE = "explore.offline_estimate"
    const val AREA_IN = "explore.offline_area_in"
    const val AREA = "explore.offline_area"
    const val PROGRESS = "explore.offline_progress"
    const val READY = "explore.offline_ready"
    const val PAUSED = "explore.offline_paused"
    const val DAMAGED = "explore.offline_damaged"
    const val INTERRUPTED = "explore.offline_interrupted"
    const val STORAGE_FULL = "explore.offline_storage_full"
    const val TOO_LARGE = "explore.offline_too_large"
    const val NOT_PERMITTED = "explore.offline_not_permitted"
    const val USAGE = "explore.offline_usage"
    const val RESUME = "explore.offline_resume"
    const val REPAIR = "explore.offline_repair"
}

/** Rounded up, so a small area never reads as 0 MB and a limit is never understated. */
internal fun wholeMegabytes(bytes: Long): Long = ceil(bytes / (1024.0 * 1024.0)).toLong()

internal fun OfflineDownload.percent(): Int = if (total <= 0) 0 else (done * 100L / total).toInt().coerceIn(0, 100)

internal fun failureText(failure: OfflineRegionFailure): String = when (failure) {
    OfflineRegionFailure.INTERRUPTED -> OfflineRegionText.INTERRUPTED
    OfflineRegionFailure.STORAGE_FULL -> OfflineRegionText.STORAGE_FULL
    OfflineRegionFailure.TOO_LARGE -> OfflineRegionText.TOO_LARGE
    OfflineRegionFailure.NOT_PERMITTED -> OfflineRegionText.NOT_PERMITTED
}

/** Opens the saved-area list from the map card. Absent while no reviewed source allows saved areas. */
@Composable
internal fun OfflineRegionsEntry(
    regions: OfflineRegions?,
    camera: MapCameraState,
    territoryOptions: AtlasTerritoryOptions,
    modifier: Modifier = Modifier,
) {
    if (regions == null || regions.source() == null && regions.regions.isEmpty()) return
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    val percent = regions.download?.percent()
    TextButton(
        onClick = { open = true },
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
    if (open) OfflineRegionsDialog(regions, camera, territoryOptions, onClose = { open = false })
}

@Composable
private fun OfflineRegionsDialog(
    regions: OfflineRegions,
    camera: MapCameraState,
    territoryOptions: AtlasTerritoryOptions,
    onClose: () -> Unit,
) {
    val strings = LocalUiStrings.current
    LaunchedEffect(regions) { regions.purge() }
    // The dialog covers the map, so the view and its country are fixed while it is open.
    val bounds = remember { camera.visibleBounds }
    val country = remember {
        WorldMapData.countryAt(
            camera.center.lon, camera.center.lat,
            includeUkConstituents = territoryOptions.includeUkConstituents,
            includeDisputedOverlays = territoryOptions.includeDisputedOverlays,
            expandedGroups = territoryOptions.isoExpandedGroups,
        )
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(strings.text(OfflineRegionText.TITLE)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()).testTag("offline-regions"),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val source = regions.source()
                if (source != null) {
                    Text(strings.text(OfflineRegionText.INTRO), style = MaterialTheme.typography.bodyMedium)
                    val view = OfflineRegionTarget.View(bounds, country)
                    val covered = regions.covers(source, view)
                    if (covered) {
                        SaveButton(regions, source, view, strings.text(OfflineRegionText.SAVE_VIEW), "offline-region-save-view")
                    } else {
                        val names = source.coverage?.territoryKeys.orEmpty().joinToString { TerritoryNames.nameFor(it, strings.language) }
                        Text(strings.text(OfflineRegionText.COVERAGE, names), style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.testTag("offline-regions-coverage"))
                    }
                    if (covered && country != null && regions.regions.none { it.wholeCountry && it.territoryKey == country }) {
                        SaveButton(regions, source, OfflineRegionTarget.Country(country),
                            strings.text(OfflineRegionText.SAVE_COUNTRY, TerritoryNames.nameFor(country, strings.language)),
                            "offline-region-save-country")
                    }
                }
                regions.startFailure?.let { FailureText(strings.text(failureText(it))) }
                regions.regions.sortedByDescending { it.createdAt }.forEach { region ->
                    RegionCard(regions, region)
                }
                if (regions.regions.isNotEmpty()) {
                    Text(
                        strings.text(OfflineRegionText.USAGE, wholeMegabytes(regions.usedBytes), wholeMegabytes(regions.totalLimit)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("offline-regions-usage"),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose, modifier = Modifier.heightIn(min = 48.dp).testTag("offline-regions-close")) {
                DisableSelection { Text(strings.text(EarthLayerText.CLOSE)) }
            }
        },
    )
}

@Composable
private fun SaveButton(
    regions: OfflineRegions,
    source: OfflineTileSource,
    target: OfflineRegionTarget,
    label: String,
    tag: String,
) {
    val strings = LocalUiStrings.current
    val estimate by produceState<Long?>(null, regions, source, target) {
        value = regions.plan(target, source)?.let { it.size * (source.typicalTileBytes * 4L / 3L) }
    }
    FilledTonalButton(
        onClick = { regions.start(target) },
        enabled = !regions.busy,
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp).testTag(tag),
    ) {
        DisableSelection {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(label, style = MaterialTheme.typography.labelLarge)
                estimate?.let {
                    Text(strings.text(OfflineRegionText.ESTIMATE, wholeMegabytes(it)), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun FailureText(text: String) = Text(
    text,
    style = MaterialTheme.typography.bodySmall,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("offline-region-failure"),
)

@Composable
private fun RegionCard(regions: OfflineRegions, region: OfflineRegion) {
    val strings = LocalUiStrings.current
    val download = regions.download?.takeIf { it.regionId == region.id }
    val failure = regions.failures[region.id]
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier.fillMaxWidth().testTag("offline-region-${region.slot}"),
    ) {
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(regionTitle(region, strings), style = MaterialTheme.typography.titleSmall)
            Text(
                regionStatus(region, download, strings),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("offline-region-status"),
            )
            if (download != null) {
                LinearProgressIndicator(progress = { download.percent() / 100f }, modifier = Modifier.fillMaxWidth())
            } else if (failure != null) {
                FailureText(strings.text(failureText(failure)))
            } else if (region.state == OfflineRegionState.DAMAGED) {
                FailureText(strings.text(OfflineRegionText.DAMAGED))
            }
            // Wraps instead of clipping with large text or long translations.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (download != null) {
                    CardAction(strings.text(UiText.COMMON_CANCEL), "offline-region-cancel", onClick = regions::cancel)
                } else {
                    if (region.state != OfflineRegionState.READY) {
                        val label = if (region.finished) OfflineRegionText.REPAIR else OfflineRegionText.RESUME
                        CardAction(strings.text(label), "offline-region-resume", !regions.busy) { regions.resume(region.id) }
                    }
                    CardAction(strings.text(UiText.REMOVE), "offline-region-remove") { regions.delete(region.id) }
                }
            }
        }
    }
}

@Composable
private fun CardAction(label: String, tag: String, enabled: Boolean = true, onClick: () -> Unit) =
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) {
        DisableSelection { Text(label) }
    }

private fun regionTitle(region: OfflineRegion, strings: UiStrings): String {
    val name = region.territoryKey?.let { TerritoryNames.nameFor(it, strings.language) }
        ?: return strings.text(OfflineRegionText.AREA)
    return if (region.wholeCountry) name else strings.text(OfflineRegionText.AREA_IN, name)
}

private fun regionStatus(region: OfflineRegion, download: OfflineDownload?, strings: UiStrings): String = when {
    download != null -> strings.text(OfflineRegionText.PROGRESS, download.percent())
    region.finished -> strings.text(
        OfflineRegionText.READY,
        wholeMegabytes(region.bytes),
        strings.date(
            Instant.fromEpochMilliseconds(region.expiresAt).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString(),
        ),
    )
    else -> strings.text(OfflineRegionText.PAUSED, wholeMegabytes(region.bytes))
}
