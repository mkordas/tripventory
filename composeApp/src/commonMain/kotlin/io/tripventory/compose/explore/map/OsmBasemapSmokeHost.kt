package io.tripventory.compose.explore.map

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TripventoryTheme
import io.tripventory.compose.encodePng
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.MapNode
import kotlinx.coroutines.CompletableDeferred
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.time.Clock

internal val LocalSyntheticOsmTiles = staticCompositionLocalOf<OsmTileController<ImageBitmap>?> { null }

private enum class Stage { Grid, Pan, Zoom, Offline, Denied }

// At (0°, 0°) four slippy tiles meet at every integer level. The magenta seams are
// baked into the PNG, so their position is independent of the marker projection.
private fun gridPng(): ByteArray {
    val bitmap = ImageBitmap(512, 512)
    val canvas = Canvas(bitmap)
    canvas.drawRect(Rect(0f, 0f, 512f, 512f), Paint().apply { color = Color.Magenta })
    canvas.drawRect(Rect(5f, 5f, 507f, 507f), Paint().apply { color = Color.Green })
    return checkNotNull(encodePng(bitmap))
}

/** Instrumentation and iOS Debug launch only. No global key, network client or real provider. */
@Composable
fun OsmBasemapSmokeHost() = TripventoryTheme {
    val origin = GeoPoint(0.0, 0.0)
    val camera = remember { MapCameraState(origin, 5.0) }
    val png = remember { gridPng() }
    var stage by remember { mutableStateOf(Stage.Grid) }
    val source = when (stage) {
        Stage.Offline, Stage.Denied -> stage
        else -> Stage.Grid
    }
    val scope = rememberCoroutineScope()
    var attempted by remember(source) { mutableStateOf(false) }
    val tiles = remember(source) {
        OsmTileController(
            provider = OsmTileProvider("SYNTH"),
            fetcher = OsmTileFetcher {
                attempted = true
                when (source) {
                    Stage.Offline -> TileFetchResult.Transient
                    Stage.Denied -> TileFetchResult.Denied(403)
                    else -> TileFetchResult.Ok(png)
                }
            },
            decode = { it.decodeToImageBitmap() },
            sizeOf = { it.width.toLong() * it.height * 4 },
            scope = scope,
            clockMs = { Clock.System.now().toEpochMilliseconds() },
        )
    }
    DisposableEffect(tiles) { onDispose { tiles.close() } }
    val layer = rememberGraphicsLayer()
    // The two draws share one camera, tile controller and map instance. Only the
    // synthetic node is omitted for the control frame, never the real renderer.
    var showMarker by remember(stage) { mutableStateOf(false) }
    val renderedControl = remember(stage) { CompletableDeferred<Unit>() }
    val renderedMarker = remember(stage) { CompletableDeferred<Unit>() }
    var verdict by remember(stage) { mutableStateOf("Loading") }
    val ready = when (source) {
        Stage.Offline -> attempted
        Stage.Denied -> tiles.disabled
        else -> {
            tiles.version
            val visible = visibleTiles(camera)
            visible.isNotEmpty() && visible.all { tiles.peek(it.key) != null }
        }
    }
    LaunchedEffect(stage) {
        renderedControl.await()
        withFrameNanos { }
        val control = layer.toImageBitmap().toPixelMap()
        showMarker = true
        renderedMarker.await()
        withFrameNanos { }
        val pixels = layer.toImageBitmap().toPixelMap()
        verdict = inspectGrid(pixels, control, camera.density, stage)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        CompositionLocalProvider(LocalSyntheticOsmTiles provides tiles) {
            val earth = rememberEarthLayerSession(true, null, AtlasTerritoryOptions())
            val markerVisible = showMarker
            ExploreMap(
                camera = camera,
                nodes = if (markerVisible) listOf(MapNode.Place("SYNTH", origin)) else emptyList(),
                selectedId = null, onTap = {}, onSettled = { _, _ -> },
                basemap = earth.requestedBasemap,
                osmBasemapContent = earth.basemapSlot,
                modifier = Modifier.size(260.dp).drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                    if (ready) {
                        if (markerVisible) renderedMarker.complete(Unit) else renderedControl.complete(Unit)
                    }
                },
            )
            with(earth) { Controls(camera.zoom) }
        }
        Text("$stage $verdict", Modifier.testTag("grid-$stage-$verdict"))
        Stage.entries.getOrNull(stage.ordinal + 1)?.let { next ->
            Button(onClick = {
                when (next) {
                    Stage.Pan -> camera.panBy(Offset(24f, 16f) * camera.density)
                    Stage.Zoom -> camera.zoomBy(2.0)
                    else -> Unit
                }
                stage = next
            }, modifier = Modifier.testTag("grid-next")) { Text(next.name) }
        }
    }
}

// Compare native rendered pixels against the commanded displacement, never camera.project().
private fun inspectGrid(frame: PixelMap, control: PixelMap, density: Float, stage: Stage): String {
    val scale = when (stage) { Stage.Grid -> 0; Stage.Pan -> 1; else -> 2 }
    fun sample(dx: Int, dy: Int) = frame[
        (frame.width / 2f + (24 * scale + dx) * density).roundToInt(),
        (frame.height / 2f + (16 * scale + dy) * density).roundToInt(),
    ]
    val center = Offset(frame.width / 2f + 24 * scale * density,
        frame.height / 2f + 16 * scale * density)
    inspectSyntheticGridMarker(frame, control, center, density)?.let { return it }
    if (stage == Stage.Offline || stage == Stage.Denied) {
        // Gulf of Guinea, off the equator and prime meridian graticules.
        val sea = sample(-40, -40)
        return if (sea.alpha > .95f && sea.red < .1f && sea.green in .07f.. .18f &&
            sea.blue in .14f.. .26f) "OK" else "Atlas missing"
    }
    for (delta in listOf(-40, 40)) {
        for (seam in listOf(sample(delta, 0), sample(0, delta))) {
            if (seam.red < .8f || seam.blue < .8f || seam.green > .2f) return "seam displaced"
        }
        val interior = sample(delta, delta)
        if (interior.green < .8f || interior.red > .2f || interior.blue > .2f) return "tile missing"
    }
    return "OK"
}

/** Independently verify the 2dp core and 3.5dp dark casing using pixel-cell geometry.
 * At DPR 1 the pixel at center+1 touches the circular boundary. Its measured
 * color must be a predominantly pale-core/casing mixture, not pure fill. */
internal fun inspectSyntheticGridMarker(
    frame: PixelMap, control: PixelMap, center: Offset, density: Float,
): String? {
    if (frame.width != control.width || frame.height != control.height) return "marker control dimensions changed"
    val core = Color(0xFFCED8DB)
    val casing = Color(0xFF061620)
    val radius = 2f * density
    val outer = 3.5f * density
    fun squared(value: Float) = value * value
    fun same(pixel: Color, expected: Color) = pixel.alpha > .95f &&
        abs(pixel.red - expected.red) <= .05f && abs(pixel.green - expected.green) <= .05f &&
        abs(pixel.blue - expected.blue) <= .05f
    fun predominantlyCore(pixel: Color): Boolean {
        if (pixel.alpha <= .95f) return false
        val fractions = listOf(
            (pixel.red - casing.red) / (core.red - casing.red),
            (pixel.green - casing.green) / (core.green - casing.green),
            (pixel.blue - casing.blue) / (core.blue - casing.blue),
        )
        // A physically mixed edge must be mostly core and all channels must
        // agree about coverage rather than accepting an arbitrary nearby color.
        return fractions.min() >= .5f && fractions.max() <= 1.05f &&
            fractions.max() - fractions.min() <= .08f
    }
    // Also examine unchanged background well beyond the entire casing, so
    // a large or displaced marker cannot hide outside the ring we test.
    val extent = outer + 2f * density
    val left = floor(center.x - extent).toInt()
    val right = ceil(center.x + extent).toInt()
    val top = floor(center.y - extent).toInt()
    val bottom = ceil(center.y + extent).toInt()
    if (left < 0 || top < 0 || right > frame.width || bottom > frame.height) return "marker outside frame"
    fun hex(pixel: Color) = pixel.toArgb().toUInt().toString(16).padStart(8, '0')
    fun failure(reason: String, x: Int, y: Int): String {
        val crop = (top until bottom).joinToString("/") { row ->
            (left until right).joinToString(",") { col -> hex(frame[col, row]) }
        }
        val controlCrop = (top until bottom).joinToString("/") { row ->
            (left until right).joinToString(",") { col -> hex(control[col, row]) }
        }
        return "$reason DPR=$density center=$center pixel=($x,$y):${hex(frame[x, y])} " +
            "control=${hex(control[x, y])} crop=$crop controlCrop=$controlCrop"
    }
    var interiorWitnesses = 0
    for (y in top until bottom) for (x in left until right) {
        val nearestX = center.x.coerceIn(x.toFloat(), x + 1f) - center.x
        val nearestY = center.y.coerceIn(y.toFloat(), y + 1f) - center.y
        val nearest = squared(nearestX) + squared(nearestY)
        val farthest = squared(maxOf(abs(x - center.x), abs(x + 1f - center.x))) +
            squared(maxOf(abs(y - center.y), abs(y + 1f - center.y)))
        val midpoint = squared(x + .5f - center.x) + squared(y + .5f - center.y)
        val pixel = frame[x, y]
        when {
            farthest <= squared(radius) -> {
                interiorWitnesses++
                if (!same(pixel, core)) return failure("marker missing core", x, y)
            }
            // A quarter physical pixel inside the boundary is enough for the
            // cell to have a majority-core witness, even with edge AA.
            midpoint <= squared(radius - .25f) -> {
                if (!predominantlyCore(pixel)) return failure("marker missing edge", x, y)
            }
            // Check the opaque casing well inside its outer rasterized edge.
            nearest >= squared(radius) && farthest <= squared(outer - .25f) -> {
                if (!same(pixel, casing)) return failure("marker casing missing or oversized core", x, y)
            }
            // Outer casing cells are still safe to classify by color when
            // wholly contained in the disk (even if near its AA boundary).
            nearest >= squared(radius) && farthest <= squared(outer) && predominantlyCore(pixel) ->
                return failure("marker oversized within casing", x, y)
            // Beyond the casing, paint can coincidentally look like a core
            // mixture (the actual magenta/green tile seam did at DPR 1).
            // An unpainted cell is compared to the same map without its node,
            // not classified by its absolute color.
            // Native AA may leave a fractional fringe just outside the ideal
            // radius. Half a physical pixel is reserved for that edge only;
            // the guard beyond it must be identical, with no RGB tolerance.
            nearest > squared(outer + .5f) && pixel.toArgb() != control[x, y].toArgb() ->
                return failure("marker changed background outside casing", x, y)
        }
    }
    if (interiorWitnesses == 0) return "marker has no interior pixel witnesses DPR=$density center=$center"
    // Preserve the original independent 3dp cardinal exclusion witness.
    for ((dx, dy) in listOf(-3 to 0, 3 to 0, 0 to -3, 0 to 3)) {
        val x = (center.x + dx * density).roundToInt()
        val y = (center.y + dy * density).roundToInt()
        if (same(frame[x, y], core)) return failure("marker oversized", x, y)
    }
    return null
}
