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
    val rendered = remember(stage) { CompletableDeferred<Unit>() }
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
        rendered.await()
        withFrameNanos { }
        val pixels = layer.toImageBitmap().toPixelMap()
        verdict = inspectGrid(pixels, camera.density, stage)
    }
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center) {
        CompositionLocalProvider(LocalSyntheticOsmTiles provides tiles) {
            val earth = rememberEarthLayerSession(true, null, AtlasTerritoryOptions())
            ExploreMap(
                camera = camera,
                nodes = listOf(MapNode.Place("SYNTH", origin)),
                selectedId = null, onTap = {}, onSettled = { _, _ -> },
                basemap = earth.requestedBasemap,
                osmBasemapContent = earth.basemapSlot,
                modifier = Modifier.size(260.dp).drawWithContent {
                    layer.record { this@drawWithContent.drawContent() }
                    drawLayer(layer)
                    if (ready) rendered.complete(Unit)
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
private fun inspectGrid(frame: PixelMap, density: Float, stage: Stage): String {
    val scale = when (stage) { Stage.Grid -> 0; Stage.Pan -> 1; else -> 2 }
    fun sample(dx: Int, dy: Int) = frame[
        (frame.width / 2f + (24 * scale + dx) * density).roundToInt(),
        (frame.height / 2f + (16 * scale + dy) * density).roundToInt(),
    ]
    // Explore's redesigned neutral fallback dot is pale stone. Keep the
    // expected pigment independent of the renderer's palette implementation.
    val fill = Color(0xFFCED8DB)
    fun isMarker(pixel: Color, tolerance: Float = .05f) = pixel.alpha > .95f &&
        abs(pixel.red - fill.red) <= tolerance && abs(pixel.green - fill.green) <= tolerance &&
        abs(pixel.blue - fill.blue) <= tolerance
    // Verify a visible area rather than a single lucky pixel. The new core
    // has a 2dp radius: the four 1dp samples are inside; the 3dp samples
    // are outside the fill. At low density a physical pixel can partially
    // intersect the dark casing, so permit bounded AA only on the neighbors.
    val neighboringTolerance = if (density < 1.5f) .12f else .05f
    if (!isMarker(sample(0, 0)) ||
        !listOf(sample(-1, 0), sample(1, 0), sample(0, -1), sample(0, 1))
            .all { isMarker(it, neighboringTolerance) }) {
        return "marker missing"
    }
    if (listOf(sample(-3, 0), sample(3, 0), sample(0, -3), sample(0, 3)).any { isMarker(it) }) {
        return "marker oversized"
    }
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
