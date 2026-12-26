package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.earth.EarthImageryPermissionStatus
import io.tripventory.shared.earth.EarthImagerySelection
import io.tripventory.shared.earth.EarthImagerySource
import io.tripventory.shared.earth.EarthImageryTile
import io.tripventory.shared.earth.EarthImageryUse
import io.tripventory.shared.earth.EarthRegistry
import io.tripventory.shared.explore.GeoBounds
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.sinh
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/** Locale keys for the Explore layer chooser and the shared Earth credit control. */
internal object EarthLayerText {
    const val LAYER_LABEL = "explore.earth_layer_label"
    const val ATLAS = "explore.earth_atlas"
    const val MAP = "explore.earth_map"
    const val SATELLITE = "explore.earth_satellite"
    const val HYBRID = "explore.earth_hybrid"
    const val UNAVAILABLE = "explore.earth_unavailable"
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
): Boolean = sources.any { source ->
    val descriptor = source.descriptor
    val expiry = descriptor.editionExpiresAt
    descriptor.permissions.display == EarthImageryPermissionStatus.ALLOWED &&
        descriptor.permissions.memory == EarthImageryPermissionStatus.ALLOWED &&
        expiry != null && now >= descriptor.accessedAt && now < expiry
}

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

internal enum class ImageryCoverage { NOT_VISIBLE, NONE, PARTIAL, FULL }

internal class ImageryCell(val key: TileKey, val selection: EarthImagerySelection.Online)

internal class ImageryPlan(val cells: List<ImageryCell>, val coverage: ImageryCoverage) {
    companion object { val Empty = ImageryPlan(emptyList(), ImageryCoverage.NOT_VISIBLE) }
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
    return ImageryPlan(cells, coverageOf(visible = distinct.size, covered = cells.size))
}

internal fun coverageOf(visible: Int, covered: Int): ImageryCoverage = when {
    visible <= 0 -> ImageryCoverage.NOT_VISIBLE
    covered <= 0 -> ImageryCoverage.NONE
    covered >= visible -> ImageryCoverage.FULL
    else -> ImageryCoverage.PARTIAL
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
    onCredits: (List<EarthCreditEntry>) -> Unit,
    onCoverage: (ImageryCoverage) -> Unit,
    modifier: Modifier = Modifier,
) {
    var plan by remember(loader) { mutableStateOf(ImageryPlan.Empty) }
    LaunchedEffect(loader, camera) {
        snapshotFlow { visibleTiles(camera).map { it.key } }
            .distinctUntilChanged()
            .collect { keys ->
                val now = Clock.System.now()
                val next = planImagery(keys) { tile, area ->
                    EarthRegistry.select(EarthImageryUse.DISPLAY, area, tile, now)
                }
                plan = next
                onCoverage(next.coverage)
                // Explicit layer selection is the opt-in; leaving composition cancels everything.
                loader.request(next.cells.map { it.selection }, networkEnabled = true)
            }
    }
    LaunchedEffect(loader) {
        snapshotFlow {
            loader.version
            plan.cells.mapNotNull { (loader.peek(it.selection.decision.request) as? EarthTexture.Ready<ImageBitmap>)?.decision }
        }.map { creditsFor(it) }.distinctUntilChanged().collect(onCredits)
    }
    DisposableEffect(loader) {
        onDispose {
            loader.request(emptyList(), networkEnabled = false)
            onCredits(emptyList())
            onCoverage(ImageryCoverage.NOT_VISIBLE)
        }
    }
    Canvas(modifier) {
        loader.version
        val alpha = osmCrossFadeAlpha(camera.zoom)
        if (alpha <= 0f) return@Canvas
        val byKey = plan.cells.associateBy { it.key }
        clipRect {
            for (placed in visibleTiles(camera)) {
                val cell = byKey[placed.key] ?: continue
                val texture = loader.peek(cell.selection.decision.request) as? EarthTexture.Ready<ImageBitmap> ?: continue
                val bitmap: ImageBitmap = texture.image
                val scale = (placed.sizePx / bitmap.width).toFloat()
                withTransform({
                    translate(placed.left.toFloat(), placed.top.toFloat())
                    scale(scale, scale, pivot = Offset.Zero)
                }) {
                    drawImage(bitmap, IntOffset.Zero, IntSize(bitmap.width, bitmap.height), alpha = alpha)
                }
            }
        }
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
    modifier: Modifier = Modifier,
) {
    if (layers.isEmpty()) return
    val strings = LocalUiStrings.current
    Row(
        modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        layers.forEach { layer ->
            FilterChip(
                selected = layer == selected,
                onClick = { onSelect(layer) },
                label = { Text(strings.text(layer.textKey)) },
                modifier = Modifier.testTag("explore-layer-${layer.tag}"),
            )
        }
    }
}
