package io.tripventory.compose.explore.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.ktor.client.HttpClient
import kotlinx.coroutines.flow.distinctUntilChanged
import org.jetbrains.compose.resources.decodeToImageBitmap
import kotlin.time.Clock

/** Dark Matter aligned to `TripventoryDarkColors` (`EXPLORE_MAP_DECISION.md` §4.1); app is dark-only. */
private val QuietSlateTint = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.92f, 0f, 0f, 0f, 4f,
            0f, 0.94f, 0f, 0f, 6f,
            0f, 0f, 1.04f, 0f, 12f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

internal const val MAX_FALLBACK_LEVELS = 4

/**
 * Creates the tile controller for the configured provider, or null when only `ATLAS` is allowed
 * (no key, or the provider already denied this process: [OsmBasemapRuntime.providerDenied]).
 */
@Composable
internal fun rememberOsmTileController(
    newClient: () -> HttpClient = { HttpClient() },
): OsmTileController<ImageBitmap>? {
    // A native smoke fixture is isolated to its own composition, including after denial.
    val fixture = LocalSyntheticOsmTiles.current
    if (fixture != null) return fixture.takeUnless { it.disabled }
    val key = OsmBasemapRuntime.tileKey
    val denied = OsmBasemapRuntime.providerDenied
    val density = LocalDensity.current.density
    val scope = rememberCoroutineScope()
    val created = remember(key, density, denied) {
        if (denied) return@remember null
        val provider = OsmTileProvider.forDensity(key, density) ?: return@remember null
        val client = newClient()
        OsmTileController<ImageBitmap>(
            provider = provider,
            fetcher = KtorOsmTileFetcher(client, provider.tilePx),
            decode = { bytes -> runCatching { bytes.decodeToImageBitmap() }.getOrNull() },
            sizeOf = { it.width.toLong() * it.height * 4L },
            scope = scope,
            clockMs = { Clock.System.now().toEpochMilliseconds() },
            onDenied = { OsmBasemapRuntime.providerDenied = true },
        ) to client
    }
    DisposableEffect(created) {
        onDispose {
            created?.first?.close()
            created?.second?.close()
        }
    }
    return created?.first
}

/**
 * Shared Compose raster basemap drawn in the same pass geometry as `MapNodeLayer`: every tile origin is
 * computed in `Double` Mercator space from the one [MapCameraState]. Missing tiles show a cached
 * ancestor, else the `ATLAS` layer underneath; nothing here can block the marker layer or show an error.
 */
@Composable
internal fun OsmBasemap(
    camera: MapCameraState,
    controller: OsmTileController<ImageBitmap>,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(controller, camera) {
        snapshotFlow { visibleTiles(camera).map { it.key } }
            .distinctUntilChanged()
            .collect { controller.request(it) }
    }
    // Leaving OSM mode (zoom below the fade start) or composition cancels loads: no off-screen fetching.
    DisposableEffect(controller) { onDispose { controller.request(emptyList()) } }
    LaunchedEffect(controller, camera) {
        snapshotFlow {
            controller.version
            val tiles = visibleTiles(camera)
            !controller.disabled && osmCrossFadeAlpha(camera.zoom) >= 1f && tiles.isNotEmpty() && tiles.all { tile ->
                (0..minOf(MAX_FALLBACK_LEVELS, tile.key.z)).any { controller.peek(tile.key.parent(it)) != null }
            }
        }.distinctUntilChanged().collect { camera.covered = it }
    }
    DisposableEffect(camera) { onDispose { camera.covered = false } }
    if (controller.disabled) return
    Canvas(modifier) {
        controller.version // redraw when tiles arrive
        val alpha = osmCrossFadeAlpha(camera.zoom)
        if (alpha <= 0f) return@Canvas
        clipRect {
            for (tile in visibleTiles(camera)) drawTile(tile, alpha, QuietSlateTint, controller::peek)
        }
    }
}

internal fun visibleTiles(camera: MapCameraState): List<PlacedTile> = placeVisibleTiles(
    centerMercatorX = MapCameraState.lonToMercatorX(camera.center.lon),
    centerMercatorY = MapCameraState.latToMercatorY(camera.center.lat),
    worldSizePx = camera.worldSizePx,
    viewportWidthPx = camera.viewportSize.width.toDouble(),
    viewportHeightPx = camera.viewportSize.height.toDouble(),
    zoom = camera.zoom,
)

/** Draws the tile, or the matching part of its nearest available ancestor. Returns the address it drew. */
internal fun DrawScope.drawTile(
    tile: PlacedTile,
    alpha: Float,
    tint: ColorFilter?,
    peek: (TileKey) -> ImageBitmap?,
): TileKey? {
    var image = peek(tile.key)
    var levels = 0
    while (image == null && levels < MAX_FALLBACK_LEVELS && tile.key.z - levels > 0) {
        levels++
        image = peek(tile.key.parent(levels))
    }
    val bitmap = image ?: return null
    val span = 1 shl levels
    val srcW = bitmap.width / span
    val srcH = bitmap.height / span
    if (srcW <= 0 || srcH <= 0) return null
    val srcX = (tile.key.x - ((tile.key.x shr levels) shl levels)) * srcW
    val srcY = (tile.key.y - ((tile.key.y shr levels) shl levels)) * srcH
    val scale = (tile.sizePx / srcW).toFloat()
    withTransform({
        translate(tile.left.toFloat(), tile.top.toFloat())
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        drawImage(
            image = bitmap,
            srcOffset = IntOffset(srcX, srcY),
            srcSize = IntSize(srcW, srcH),
            dstOffset = IntOffset.Zero,
            dstSize = IntSize(srcW, srcH),
            alpha = alpha,
            colorFilter = tint,
        )
    }
    return tile.key.parent(levels)
}

/** Linked credits in the map card, outside the marker viewport (TV-888, condition 3). */
@Composable
internal fun RasterAttribution(credits: List<TileCredit>, modifier: Modifier) {
    if (credits.isEmpty()) return
    val link = SpanStyle(color = MaterialTheme.colorScheme.onSurface, textDecoration = TextDecoration.Underline)
    val text = remember(link, credits) {
        buildAnnotatedString {
            credits.forEachIndexed { index, credit ->
                append(if (index == 0) "© " else ", © ")
                withLink(LinkAnnotation.Url(credit.url)) {
                    withStyle(link) { append(credit.name) }
                }
            }
        }
    }
    Text(
        text = text,
        color = MaterialTheme.colorScheme.onSurface,
        fontSize = 11.sp,
        modifier = modifier
            .padding(6.dp)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f), RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp)
            .testTag("explore-map-attribution"),
    )
}
