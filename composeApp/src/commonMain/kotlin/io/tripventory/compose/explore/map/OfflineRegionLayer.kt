package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.receiveAsFlow
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.time.Clock

internal data class RegionTile(val regionId: String, val key: TileKey)

/** Decodes saved tiles that are on screen, inside the shared image budget. It has no way to reach the network. */
internal class OfflineRegionTiles<T : Any>(
    private val regions: OfflineRegions,
    private val decode: (ByteArray) -> T?,
    private val sizeOf: (T) -> Long,
    scope: CoroutineScope,
    clockMs: () -> Long,
    budget: ImageBudget = mapImages,
) {
    private class Placed(val region: OfflineRegion, val plan: TilePlan)

    private var placed: List<Placed> = emptyList()
    private var wanted: Set<RegionTile> = emptySet()
    private val broken = mutableSetOf<RegionTile>()
    private val loads = VisibleLoads<RegionTile>(scope)
    private val cache = ImageLru<RegionTile, T>(budget, Long.MAX_VALUE, clockMs, { it in wanted }) { version++ }

    /** Changes with the drawable tiles. */
    var version by mutableIntStateOf(0)
        private set

    /** Changes when a tile turned out unusable and an ancestor should be tried. Eviction must not re-request. */
    var retries by mutableIntStateOf(0)
        private set

    /** The newest region wins where two overlap. */
    fun show(visible: Collection<TileKey>, drawable: List<OfflineRegion>) {
        if (placed.map { it.region.id } != drawable.map { it.id } || placed.map { it.region.state } != drawable.map { it.state }) {
            // A repaired region gets its tiles read again.
            broken.clear()
        }
        placed = drawable.filter(regions::isDrawable).sortedByDescending { it.createdAt }.map { region ->
            placed.firstOrNull { it.region.id == region.id && it.region.runs == region.runs }
                ?.let { Placed(region, it.plan) } ?: Placed(region, TilePlan(region.runs))
        }
        val ids = placed.mapTo(mutableSetOf()) { it.region.id }
        cache.removeWhere { it.regionId !in ids }
        wanted = visible.mapNotNullTo(mutableSetOf(), ::nearest)
        loads.retain(wanted)
        for (tile in wanted) if (cache[tile] == null) load(tile)
    }

    fun peek(key: TileKey): T? = placed.firstNotNullOfOrNull {
        if (regions.isDrawable(it.region)) cache[RegionTile(it.region.id, key)] else null
    }

    fun creditsOf(drawn: Collection<TileKey>): List<TileCredit> = drawn.mapNotNull { key ->
        placed.firstOrNull { regions.isDrawable(it.region) && cache[RegionTile(it.region.id, key)] != null }?.region
    }.distinctBy { it.id }.flatMap { it.credits }.distinct()

    fun close() {
        wanted = emptySet()
        loads.retain(wanted)
        cache.clear()
    }

    /** The saved tile that shows most detail for [key]: itself, or an ancestor that can still be enlarged. */
    private fun nearest(key: TileKey): RegionTile? {
        for (levels in 0..minOf(MAX_FALLBACK_LEVELS, key.z)) {
            val at = key.parent(levels)
            placed.firstOrNull { it.plan.indexOf(at) >= 0 && RegionTile(it.region.id, at) !in broken }
                ?.let { return RegionTile(it.region.id, at) }
        }
        return null
    }

    private fun load(tile: RegionTile) = loads.start(tile) {
        val region = placed.firstOrNull { it.region.id == tile.regionId }?.region ?: return@start
        val bytes = regions.readTile(region, tile.key)
        val size = bytes?.let(::tileDimensions)?.let { (w, h) -> w.toLong() * h * 4 }
        val admission = if (bytes == null || size == null) ImageAdmission.INVALID else {
            cache.admit(tile, size, valid = { regions.isDrawable(region) }) {
                decode(bytes)?.takeIf { sizeOf(it) in 1..size }
            }
        }
        when (admission) {
            ImageAdmission.STORED -> regions.touch(region)
            // Other maps hold the memory right now; the tile itself is fine.
            ImageAdmission.NO_BUDGET -> Unit
            ImageAdmission.INVALID -> {
                broken += tile
                retries++
            }
        }
    }
}

/** Saved tiles over the Atlas. [onCredits] receives the credits of regions with pixels on screen, never others. */
@Composable
internal fun OfflineRegionBasemap(
    camera: MapCameraState,
    regions: OfflineRegions,
    onCredits: (List<TileCredit>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val tiles = remember(regions) {
        OfflineRegionTiles<ImageBitmap>(
            regions = regions,
            decode = { bytes -> runCatching { bytes.decodeToImageBitmap() }.getOrNull() },
            sizeOf = { it.width.toLong() * it.height * 4L },
            scope = scope,
            clockMs = { Clock.System.now().toEpochMilliseconds() },
        )
    }
    val credits = remember(tiles) { Channel<List<TileCredit>>(Channel.CONFLATED) }
    LaunchedEffect(tiles, camera) {
        snapshotFlow { Triple(visibleTiles(camera).map { it.key }, regions.drawable(), tiles.retries) }
            .distinctUntilChanged()
            .collect { (visible, drawable, _) -> tiles.show(visible, drawable) }
    }
    LaunchedEffect(credits) { credits.receiveAsFlow().distinctUntilChanged().collect { onCredits(it) } }
    DisposableEffect(tiles) {
        onDispose {
            tiles.close()
            credits.close()
            onCredits(emptyList())
        }
    }
    Canvas(modifier) {
        tiles.version // redraw when tiles arrive
        val alpha = osmCrossFadeAlpha(camera.zoom)
        val drawn = mutableSetOf<TileKey>()
        if (alpha > 0f) clipRect {
            for (tile in visibleTiles(camera)) drawTile(tile, alpha, tint = null, peek = tiles::peek)?.let(drawn::add)
        }
        credits.trySend(tiles.creditsOf(drawn))
    }
}
