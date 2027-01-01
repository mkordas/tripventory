package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.FilterChip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImageryDescriptor
import io.tripventory.shared.earth.EarthImageryDecision
import io.tripventory.shared.earth.EarthImagerySelection
import io.tripventory.shared.earth.EarthImagerySource
import io.tripventory.shared.earth.EarthImageryTile
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.earth.EarthRegistry
import io.tripventory.shared.explore.GeoBounds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/** Locale keys for the Explore layer chooser and the shared Earth credit control. */
internal object EarthLayerText {
    const val LAYER_LABEL = "explore.earth_layer_label"
    const val ATLAS = "explore.earth_atlas"
    const val MAP = "explore.earth_map"
    const val SATELLITE = "explore.earth_satellite"
    const val HYBRID = "explore.earth_hybrid"
    const val UNAVAILABLE = "explore.earth_unavailable"
    const val PARTIAL = "explore.earth_partial"
    const val CREDIT_BUTTON = "explore.earth_credit_button"
    const val CREDIT_TITLE = "explore.earth_credit_title"
    const val AERIAL = "explore.earth_aerial"
    const val SATELLITE_KIND = "explore.earth_satellite_kind"
    const val EDITION = "explore.earth_edition"
    const val RESOLUTION = "explore.earth_resolution"
    const val CAPTURED = "explore.earth_captured"
    const val DATE_UNKNOWN = "explore.earth_date_unknown"
    const val PRIVACY = "explore.earth_privacy"
    const val CLOSE = "explore.earth_close"
}

/** User-selectable Explore base layers. [tag] completes the `explore-layer-<layer>` test tag. */
internal enum class ExploreLayer(val tag: String, val textKey: String, val imagery: Boolean) {
    ATLAS("atlas", EarthLayerText.ATLAS, false),
    MAP("map", EarthLayerText.MAP, false),
    SATELLITE("satellite", EarthLayerText.SATELLITE, true),
    HYBRID("hybrid", EarthLayerText.HYBRID, true),
}

/** A source is shown only with documented display + memory rights and an unexpired reviewed edition. */
internal fun displayImageryAvailable(
    now: Instant,
    sources: List<EarthImagerySource> = EarthRegistry.reviewed,
): Boolean = eligibleDisplaySources(now,sources).isNotEmpty()

internal fun eligibleDisplaySources(now: Instant, sources: List<EarthImagerySource>): List<EarthImagerySource> = sources.filter { source ->
    val descriptor = source.descriptor
    val expiry = descriptor.editionExpiresAt
    descriptor.permissions.display == EarthImageryPermissionStatus.ALLOWED &&
        descriptor.permissions.memory == EarthImageryPermissionStatus.ALLOWED &&
        expiry != null && now >= descriptor.accessedAt && now < expiry
}

/** No ongoing clock job for the current unqualified registry. Valid leases are retired even on a stationary map. */
@Composable
internal fun rememberDisplaySources(sources: List<EarthImagerySource> = EarthRegistry.reviewed): List<EarthImagerySource> {
    var eligible by remember(sources) { mutableStateOf(eligibleDisplaySources(Clock.System.now(),sources)) }
    LaunchedEffect(sources) {
        while (true) {
            val now = Clock.System.now()
            eligible = eligibleDisplaySources(now,sources)
            val next = sources.asSequence().map { it.descriptor }.filter {
                it.permissions.display == EarthImageryPermissionStatus.ALLOWED &&
                    it.permissions.memory == EarthImageryPermissionStatus.ALLOWED &&
                    it.editionExpiresAt?.let { expiry -> expiry > now } == true
            }.flatMap { sequenceOf(it.accessedAt,requireNotNull(it.editionExpiresAt)) }
                .filter { it > now }.minOrNull() ?: break
            // Wake at the actual boundary; periodically recheck active leases after wall-clock adjustments.
            delay((next - now).inWholeMilliseconds.coerceIn(1L,1000L))
        }
    }
    return eligible
}

/** Evaluated at actual request/decoded-pixel admission, including a queued permit. */
internal fun earthLayerRequestAllowed(
    descriptor: EarthImageryDescriptor,
    selected: ExploreLayer?,
    accepted: Set<EarthImageryDescriptor>,
    current: Set<EarthImageryDescriptor>,
    active: Boolean,
    disconnected: Boolean,
    now: Instant,
): Boolean = active && !disconnected && selected?.imagery == true &&
    current.isNotEmpty() && accepted.containsAll(current) && descriptor in current &&
    descriptor.permissions.display == EarthImageryPermissionStatus.ALLOWED &&
    descriptor.permissions.memory == EarthImageryPermissionStatus.ALLOWED &&
    now >= descriptor.accessedAt && descriptor.editionExpiresAt?.let { now < it } == true

/** An empty registry yields no chooser at all, so the map looks as it did before this feature. */
internal fun availableLayers(osmAvailable: Boolean, imageryAvailable: Boolean): List<ExploreLayer> =
    if (!imageryAvailable) emptyList()
    else listOfNotNull(
        ExploreLayer.ATLAS, ExploreLayer.MAP.takeIf { osmAvailable }, ExploreLayer.SATELLITE, ExploreLayer.HYBRID,
    )

/** A remembered choice survives partial coverage; it only falls back when the layer cannot exist at all. */
internal fun resolveLayerChoice(choice: ExploreLayer?, available: List<ExploreLayer>, osmAvailable: Boolean): ExploreLayer {
    val default = if (osmAvailable) ExploreLayer.MAP else ExploreLayer.ATLAS
    return when {
        choice == null -> default
        available.isEmpty() -> default
        choice in available -> choice
        else -> default
    }
}

internal enum class ImageryCoverage { NOT_VISIBLE, LOADING, NONE, PARTIAL, FULL }

internal class ImageryCell(val key: TileKey, val selection: EarthImagerySelection.Online)

internal class ImageryPlan(val cells: List<ImageryCell>, val coverage: ImageryCoverage, val visibleKeys: Set<TileKey>) {
    companion object { val Empty = ImageryPlan(emptyList(), ImageryCoverage.NOT_VISIBLE, emptySet()) }
}

internal fun tileBounds(key: TileKey): GeoBounds {
    val count = (1L shl key.z).toDouble()
    fun lon(col: Long) = col / count * 360.0 - 180.0
    fun lat(row: Long) = atan(sinh(PI * (1.0 - 2.0 * row / count))) * 180.0 / PI
    return GeoBounds(lat(key.y + 1L), lon(key.x.toLong()), lat(key.y.toLong()), lon(key.x + 1L))
}

/** Asks the registry once per visible tile; a tile outside every source simply contributes no pixels. */
internal fun planImagery(
    tiles: Collection<TileKey>,
    select: (EarthImageryTile, GeoBounds) -> EarthImagerySelection,
): ImageryPlan {
    val distinct = tiles.distinct()
    if (distinct.isEmpty()) return ImageryPlan.Empty
    val cells = distinct.mapNotNull { key ->
        val tile = EarthImageryTile(key.z, key.x.toLong(), key.y.toLong(), "1x", "default")
        (select(tile, tileBounds(key)) as? EarthImagerySelection.Online)?.let { ImageryCell(key, it) }
    }
    return ImageryPlan(cells, coverageOf(visible = distinct.size, covered = cells.size),distinct.toSet())
}

internal fun coverageOf(visible: Int, covered: Int): ImageryCoverage = when {
    visible <= 0 -> ImageryCoverage.NOT_VISIBLE
    covered <= 0 -> ImageryCoverage.NONE
    covered >= visible -> ImageryCoverage.FULL
    else -> ImageryCoverage.PARTIAL
}

internal fun drawnCoverage(visible: Set<TileKey>, drawn: Set<TileKey>, pending: Boolean): ImageryCoverage {
    val covered = visible.count { it in drawn }
    return if (visible.isNotEmpty() && covered == 0 && pending) ImageryCoverage.LOADING
    else coverageOf(visible.size,covered)
}

/**
 * Tiles do not overlap in the global Mercator grid. Count their clipped, actually drawn
 * pixel rectangles (including wrapped placements), rather than the capped request keys.
 */
internal fun coversImageryViewport(
    placements: List<PlacedTile>,
    width: Double,
    height: Double,
): Boolean {
    if (width <= 0.0 || height <= 0.0) return false
    val area = placements.sumOf { imageryClippedArea(it, width, height) }
    // Floating point seam rounding, not a physical uncovered tile.
    return area >= width * height * (1.0 - 1e-9)
}

private fun imageryClippedArea(tile: PlacedTile, width: Double, height: Double): Double =
    max(0.0, min(width, tile.left + tile.sizePx) - max(0.0, tile.left)) *
        max(0.0, min(height, tile.top + tile.sizePx) - max(0.0, tile.top))

private data class ImageryFrame(val credits: List<EarthCreditEntry>, val coverage: ImageryCoverage)
private data class DrawImageryCell(val key: TileKey, val decision: EarthImageryDecision.Allowed)
private data class DrawImageryPlan(val cells: List<DrawImageryCell>, val visibleKeys: Set<TileKey>) {
    companion object { val Empty = DrawImageryPlan(emptyList(), emptySet()) }
}

/**
 * Registry-selected imagery drawn in the same pass geometry as [OsmBasemap], with no tint.
 * Pixels are the only thing that earns a credit: [onCredits] receives sources of tiles that are
 * decoded and drawn, never of requested, failed or off-screen ones.
 */
@Composable
internal fun EarthImageryBasemap(
    camera: MapCameraState,
    loader: EarthImageryLoader,
    displaySources: List<EarthImagerySource>,
    fixture: SyntheticEarthFixture?,
    networkEnabled: Boolean,
    canRequest: (EarthImageryDescriptor) -> Boolean,
    onCredits: (List<EarthCreditEntry>) -> Unit,
    onCoverage: (ImageryCoverage) -> Unit,
    modifier: Modifier = Modifier,
) {
    var plan by remember(loader) { mutableStateOf(DrawImageryPlan.Empty) }
    val frames = remember(loader) { Channel<ImageryFrame>(Channel.CONFLATED) }
    LaunchedEffect(loader,camera,displaySources,fixture,networkEnabled) {
        if (!networkEnabled) {
            plan = DrawImageryPlan.Empty
            loader.request(emptyList(), networkEnabled = false)
            return@LaunchedEffect
        }
        snapshotFlow { visibleTiles(camera).map { it.key } }
            .distinctUntilChanged()
            .collect { keys ->
                val now = Clock.System.now()
                if (fixture != null) {
                    val cells = keys.distinct().mapNotNull { key -> fixture.decision(key)?.let { DrawImageryCell(key, it) } }
                    plan = DrawImageryPlan(cells, keys.toSet())
                    loader.requestSynthetic(fixture, cells.map { it.decision },
                        canRequest = canRequest)
                } else {
                    val next = planImagery(keys) { tile, area ->
                        val selection = EarthRegistry.select(EarthImageryUse.DISPLAY, area, tile, now)
                        if (selection is EarthImagerySelection.Online &&
                            displaySources.none { it.descriptor == selection.decision.descriptor })
                            EarthImagerySelection.InstalledArt else selection
                    }
                    plan = DrawImageryPlan(next.cells.map { DrawImageryCell(it.key, it.selection.decision) }, next.visibleKeys)
                    loader.request(next.cells.map { it.selection }, networkEnabled = true,
                        canRequest = canRequest)
                }
            }
    }
    // The atlas rests under opaque pictures. Not at once, because every move brings a new edge that is still loading.
    var full by remember(loader) { mutableStateOf(false) }
    LaunchedEffect(loader, camera) {
        snapshotFlow { full to (osmCrossFadeAlpha(camera.zoom) >= 1f) }.collectLatest { (full, opaque) ->
            if (opaque) delay(if (full) 600 else 1500)
            camera.covered = full && opaque
        }
    }
    // Evidence is emitted only after the actual DrawScope drew those images, not from a
    // requested/decoded plan. In particular, do not call mutating cache.peek in snapshotFlow.
    LaunchedEffect(loader,frames) {
        frames.receiveAsFlow().distinctUntilChanged().collect { frame ->
            onCredits(frame.credits)
            onCoverage(frame.coverage)
            full = frame.coverage == ImageryCoverage.FULL
        }
    }
    DisposableEffect(loader) {
        onDispose {
            frames.close()
            loader.request(emptyList(), networkEnabled = false)
            onCredits(emptyList())
            onCoverage(ImageryCoverage.NOT_VISIBLE)
            camera.covered = false
        }
    }
    Canvas(modifier) {
        loader.version
        val alpha = osmCrossFadeAlpha(camera.zoom)
        if (alpha <= 0f) {
            frames.trySend(ImageryFrame(emptyList(),ImageryCoverage.NOT_VISIBLE))
            return@Canvas
        }
        val placements = visibleTiles(camera).filter {
            imageryClippedArea(it, size.width.toDouble(), size.height.toDouble()) > 0.0
        }
        val visible = placements.mapTo(mutableSetOf()) { it.key }
        if (!networkEnabled || OfflineMode.disconnected.value) {
            frames.trySend(ImageryFrame(emptyList(),drawnCoverage(visible,emptySet(),false)))
            return@Canvas
        }
        val byKey = plan.cells.associateBy { it.key }
        val drawn = mutableSetOf<TileKey>()
        val drawnPlacements = mutableListOf<PlacedTile>()
        val decisions = mutableListOf<io.tripventory.shared.earth.EarthImageryDecision.Allowed>()
        var pending = visible != plan.visibleKeys
        clipRect {
            for (placed in placements) {
                val cell = byKey[placed.key] ?: continue
                if (fixture == null && displaySources.none { it.descriptor == cell.decision.descriptor }) continue
                if (fixture != null && (!fixture.eligible() || fixture.descriptor != cell.decision.descriptor)) continue
                if (!canRequest(cell.decision.descriptor)) continue
                val request = cell.decision.request
                val texture = loader.peek(request) as? EarthTexture.Ready<ImageBitmap>
                if (texture == null) {
                    pending = pending || loader.pending(request)
                    continue
                }
                val bitmap: ImageBitmap = texture.image
                val scale = (placed.sizePx / bitmap.width).toFloat()
                withTransform({
                    translate(placed.left.toFloat(), placed.top.toFloat())
                    scale(scale, scale, pivot = Offset.Zero)
                }) {
                    drawImage(bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), alpha = alpha)
                }
                drawn += placed.key
                drawnPlacements += placed
                decisions += texture.decision
            }
        }
        val coverage = drawnCoverage(visible, drawn, pending).let {
            if (it == ImageryCoverage.FULL &&
                !coversImageryViewport(drawnPlacements, size.width.toDouble(), size.height.toDouble()))
                ImageryCoverage.PARTIAL
            else it
        }
        frames.trySend(ImageryFrame(creditsFor(decisions), coverage))
    }
}

@Composable
internal fun rememberEarthImageryLoader(): EarthImageryLoader {
    val scope = rememberCoroutineScope()
    val loader = remember { EarthImageryLoader(scope) }
    DisposableEffect(loader) { onDispose { loader.close() } }
    return loader
}

/** Four-way chooser in the map card footer: outside the marker viewport, bottom sheet and navigation. */
@Composable
internal fun ExploreLayerChooser(
    layers: List<ExploreLayer>,
    selected: ExploreLayer,
    onSelect: (ExploreLayer) -> Unit,
    displayDescriptors: Set<EarthImageryDescriptor>,
    modifier: Modifier = Modifier,
) {
    if (layers.isEmpty()) return
    val strings = LocalUiStrings.current
    var pending by remember { mutableStateOf<Pair<ExploreLayer, Set<EarthImageryDescriptor>>?>(null) }
    LaunchedEffect(displayDescriptors) {
        if (pending?.second != displayDescriptors) pending = null
    }
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp)
            .semantics { contentDescription = strings.text(EarthLayerText.LAYER_LABEL) }.testTag("explore-layer-chooser"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        layers.forEach { layer ->
            FilterChip(
                selected = layer == selected,
                onClick = { if (layer.imagery && layer != selected) pending = layer to displayDescriptors else onSelect(layer) },
                label = { Text(strings.text(layer.textKey)) },
                modifier = Modifier.testTag("explore-layer-${layer.tag}"),
            )
        }
    }
    pending?.let { (layer, disclosedDescriptors) ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(strings.text(layer.textKey)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(if (disclosedDescriptors.all { it.sourceId == SYNTHETIC_EARTH_SOURCE })
                        "Generated test image only. No external tile request."
                    else strings.text(EarthLayerText.PRIVACY))
                    disclosedDescriptors.map { it.networkDestination }.distinct().sorted().forEach { Text(it) }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pending = null
                        if (layer in layers && disclosedDescriptors == displayDescriptors) onSelect(layer)
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("earth-layer-confirm"),
                ) {
                    DisableSelection { Text(strings.text(layer.textKey)) }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { pending = null },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("earth-layer-dismiss"),
                ) {
                    DisableSelection { Text(strings.text(EarthLayerText.CLOSE)) }
                }
            },
        )
    }
}
