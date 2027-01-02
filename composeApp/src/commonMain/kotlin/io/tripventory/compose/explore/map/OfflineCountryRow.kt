package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.map.WorldMapRing
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.min
import kotlin.time.Instant

private const val STREET_ZOOM = 13

@Composable
internal fun OfflineCountryRow(regions: OfflineRegions, key: String, name: String, outline: List<WorldMapRing>) {
    Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth().testTag("offline-region-$key")) {
        CountryLine(regions, key, name, outline, note = null, tagPrefix = "offline-region",
            Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp))
    }
}

/** The same country inside the card of upcoming flights, with the day of departure. */
@Composable
internal fun OfflineTripRow(regions: OfflineRegions, trip: OfflineTrip, name: String, outline: List<WorldMapRing>) {
    val strings = LocalUiStrings.current
    CountryLine(regions, trip.key, name, outline, note = strings.text(OfflineRegionText.TRIP_DATE, strings.date(trip.date.toString())),
        tagPrefix = "offline-trip", Modifier.fillMaxWidth().testTag("offline-trip-${trip.key}"))
}

@Composable
private fun CountryLine(
    regions: OfflineRegions, key: String, name: String, outline: List<WorldMapRing>, note: String?, tagPrefix: String, modifier: Modifier,
) {
    val strings = LocalUiStrings.current
    val region = regions.regionOf(key)
    val download = regions.download?.takeIf { it.key == key }
    val queued = key in regions.queued
    val failure = regions.failures[key]
    val problem = when {
        download != null || queued -> null
        failure == OfflineRegionFailure.INTERRUPTED -> OfflineRegionText.INTERRUPTED
        failure == OfflineRegionFailure.RELAY_PAUSED -> OfflineRegionText.RELAY_PAUSED
        failure == OfflineRegionFailure.STORAGE_FULL -> OfflineRegionText.STORAGE_FULL
        failure == OfflineRegionFailure.NOT_PERMITTED -> OfflineRegionText.NOT_PERMITTED
        region?.state == OfflineRegionState.DAMAGED -> OfflineRegionText.DAMAGED
        else -> null
    }
    Column(modifier) {
    Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CountryShape(
            outline,
            filled = when {
                download != null -> download.percent() / 100f
                region?.finished == true -> 1f
                else -> 0f
            },
            color = if (download == null) TripventorySemanticColors.success else MaterialTheme.colorScheme.primary,
        )
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleSmall)
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                status(regions, key, region, download, queued, failure, strings),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("$tagPrefix-status-$key"),
            )
        }
        when {
            download != null || queued ->
                TextButton(onClick = { regions.cancel(key) }, modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-cancel-$key")) {
                    Text(strings.text(UiText.COMMON_CANCEL))
                }
            region != null -> {
                if (region.state != OfflineRegionState.READY) {
                    TextButton(onClick = { regions.start(key) }, modifier = Modifier.heightIn(min = 48.dp).testTag("$tagPrefix-resume-$key")) {
                        Text(strings.text(if (region.finished) OfflineRegionText.REPAIR else OfflineRegionText.RESUME))
                    }
                }
                Action(TripventoryIcons.Delete, strings.text(OfflineRegionText.REMOVE, name), "$tagPrefix-remove-$key") { regions.delete(key) }
            }
            else -> FilledTonalIconButton(onClick = { regions.start(key) }, modifier = Modifier.size(48.dp).testTag("$tagPrefix-save-$key")) {
                Icon(TripventoryIcons.Download, contentDescription = strings.text(OfflineRegionText.DOWNLOAD, name), modifier = Modifier.size(20.dp))
            }
        }
    }
    // A map can work without a data plan. Keep this local and independent of the download controls.
    if (note != null && region?.state == OfflineRegionState.READY && problem == null) {
        Text(strings.text("cp.net.map"), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 56.dp, bottom = 4.dp).testTag("offline-trip-data-$key"))
    }
    // Below the row, so a long message has the whole width next to the buttons.
    if (problem != null) Text(
        strings.text(problem),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(start = 56.dp, end = 12.dp, bottom = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite }.testTag("$tagPrefix-failure-$key"),
    )
    }
}

@Composable
private fun Action(icon: ImageVector, description: String, tag: String, onClick: () -> Unit) =
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).testTag(tag)) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }

private fun status(
    regions: OfflineRegions, key: String, region: OfflineRegion?, download: OfflineDownload?, queued: Boolean,
    failure: OfflineRegionFailure?, strings: UiStrings,
): String = when {
    download != null -> strings.text(OfflineRegionText.PROGRESS, download.percent())
    queued -> strings.text(OfflineRegionText.QUEUED)
    region?.finished == true -> strings.text(
        OfflineRegionText.READY,
        wholeMegabytes(region.bytes),
        strings.date(Instant.fromEpochMilliseconds(region.expiresAt).toLocalDateTime(TimeZone.currentSystemDefault()).date.toString()),
    )
    failure == OfflineRegionFailure.WAITING_FOR_WIFI -> strings.text(OfflineRegionText.WIFI)
    region != null -> strings.text(OfflineRegionText.PAUSED, wholeMegabytes(region.bytes))
    else -> regions.packs()[key]?.let { contents(it, regions, strings) }.orEmpty()
}

/** Size, and where the map goes down to street level. A browser may keep less detail, so it promises less. */
private fun contents(pack: OfflineCountryPack, regions: OfflineRegions, strings: UiStrings): String {
    val size = regions.sizeOf(pack) ?: return strings.text(OfflineRegionText.STORAGE_FULL)
    val megabytes = strings.integer(wholeMegabytes(size))
    val streets = regions.detailOf(pack) == STREET_ZOOM
    return when {
        streets && pack.cityCount > 0 -> {
            val more = pack.cityCount - pack.cities.size
            strings.text(OfflineRegionText.STREETS, megabytes, pack.cities.joinToString() + if (more > 0) " +$more" else "")
        }
        streets -> strings.text(OfflineRegionText.STREETS_ALL, megabytes)
        else -> strings.text(OfflineRegionText.SIZE, megabytes)
    }
}

/** The country's outline, filling from the bottom while its map downloads. */
@Composable
private fun CountryShape(rings: List<WorldMapRing>, filled: Float, color: Color) {
    val points = remember(rings) { countryOutline(rings) }
    val empty = MaterialTheme.colorScheme.surfaceContainerHighest
    val edge = MaterialTheme.colorScheme.outline
    Canvas(Modifier.size(44.dp)) {
        val path = Path()
        for (ring in points) {
            ring.forEachIndexed { index, point ->
                val at = Offset(point.x * size.width, point.y * size.height)
                if (index == 0) path.moveTo(at.x, at.y) else path.lineTo(at.x, at.y)
            }
            path.close()
        }
        drawPath(path, empty)
        if (filled > 0f) clipRect(top = size.height * (1f - filled)) { drawPath(path, color) }
        drawPath(path, edge, style = Stroke(1.dp.toPx() * 0.6f))
    }
}

/**
 * Outline in a unit square. Far-away small islands are left out, or the mainland would shrink to a dot, and
 * parts across the antimeridian move next to the mainland.
 */
internal fun countryOutline(rings: List<WorldMapRing>): List<List<Offset>> {
    fun area(ring: WorldMapRing) = (ring.maxLon - ring.minLon) * (ring.maxLat - ring.minLat)
    val main = rings.maxByOrNull(::area) ?: return emptyList()
    val centre = (main.minLon + main.maxLon) / 2f
    fun shift(ring: WorldMapRing): Float {
        val middle = (ring.minLon + ring.maxLon) / 2f
        return if (middle - centre > 180f) -360f else if (middle - centre < -180f) 360f else 0f
    }
    val reach = maxOf(main.maxLon - main.minLon, main.maxLat - main.minLat) * 0.6f
    val shown = rings.filter { ring ->
        val by = shift(ring)
        area(ring) > area(main) * 0.15f || ring.minLon + by < main.maxLon + reach && ring.maxLon + by > main.minLon - reach &&
            ring.minLat < main.maxLat + reach && ring.maxLat > main.minLat - reach
    }
    val projected = shown.map { ring ->
        List(ring.coordinates.size / 2) { i ->
            val lon = (ring.coordinates[i * 2] + shift(ring)).toDouble()
            Offset(((lon + 180.0) / 360.0).toFloat(), MapCameraState.latToMercatorY(ring.coordinates[i * 2 + 1].toDouble()).toFloat())
        }
    }.filter { it.isNotEmpty() }
    val all = projected.flatten()
    if (all.isEmpty()) return emptyList()
    val left = all.minOf { it.x }
    val top = all.minOf { it.y }
    val width = all.maxOf { it.x } - left
    val height = all.maxOf { it.y } - top
    val scale = 1f / maxOf(width, height, 1e-6f)
    val pad = Offset((1f - width * scale) / 2f, (1f - height * scale) / 2f)
    return projected.map { ring ->
        ring.map { Offset(min(1f, (it.x - left) * scale + pad.x), min(1f, (it.y - top) * scale + pad.y)) }
    }
}
