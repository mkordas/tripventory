package io.tripventory.compose.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import io.tripventory.compose.art.ArtLod
import io.tripventory.compose.art.InkState
import io.tripventory.compose.art.LocalPlaceArtStore
import io.tripventory.compose.art.PlaceArtRasterizer
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.EntityDetailDto

/** One collected landmark on the map: a visited curated sight with known coordinates. Display only; it is not a visit by itself. */
internal data class CollectedLandmarkPin(
    val geoEntityId: String,
    val name: String,
    val category: CollectibleCategory,
    val latitude: Double,
    val longitude: Double,
    val artKey: String? = null
)

/**
 * The emblem for a curated sight. The entity's own subcategory wins when it names an emblem. Otherwise the catalogue's
 * `CULTURAL` / `NATURAL` split decides; the catalogue has no finer category, so that fallback is deliberately coarse.
 */
internal fun collectibleCategoryFor(sightCategoryCode: String, entityCategoryCode: String?): CollectibleCategory {
    return CollectibleCategory.fromPlaceCode(entityCategoryCode) ?: when (sightCategoryCode.trim().uppercase()) {
        "NATURAL" -> CollectibleCategory.NATIONAL_PARK
        "CULTURAL" -> CollectibleCategory.MONUMENT
        else -> CollectibleCategory.LANDMARK
    }
}

/**
 * Pins for every visited curated sight whose coordinates are known. Unvisited sights and places without coordinates are left out,
 * never guessed. Coordinates are fetched only for visited sights, so the cost grows with the user's own collection.
 */
internal suspend fun loadCollectedLandmarkPins(api: TravelDataApi): List<CollectedLandmarkPin> {
    val visited = cancellableRunCatching { api.listTopSights() }.getOrNull().orEmpty().filter { it.visited }
    return visited.mapNotNull { sight ->
        val detail: EntityDetailDto = cancellableRunCatching { api.entityDetail(sight.geoEntityId) }.getOrNull()
            ?: return@mapNotNull null
        val latitude = detail.latitude ?: return@mapNotNull null
        val longitude = detail.longitude ?: return@mapNotNull null
        CollectedLandmarkPin(
            geoEntityId = sight.geoEntityId,
            name = sight.name,
            category = collectibleCategoryFor(sight.categoryCode, detail.categoryCode),
            latitude = latitude,
            longitude = longitude,
            artKey = detail.artKey ?: sight.illustrationAssetKey
        )
    }
}

/** Composable state for [loadCollectedLandmarkPins]. Reloads when the account or [refreshKey] changes. */
@Composable
internal fun rememberCollectedLandmarkPins(
    api: TravelDataApi,
    accountNamespace: String,
    refreshKey: Any? = null
): List<CollectedLandmarkPin> {
    var pins by remember(accountNamespace, refreshKey) { mutableStateOf<List<CollectedLandmarkPin>>(emptyList()) }
    LaunchedEffect(api, accountNamespace, refreshKey) { pins = loadCollectedLandmarkPins(api) }
    return pins
}

/** Load and rasterize only actual bundled artwork. Missing keys retain the existing star. */
@Composable
internal fun rememberCollectedLandmarkGlyphs(pins: List<CollectedLandmarkPin>, darkTheme: Boolean, sizePx: Int): Map<String, ImageBitmap> {
    val store = LocalPlaceArtStore.current
    val keys = remember(pins) { pins.mapNotNull { it.artKey }.distinct().sorted() }
    var glyphs by remember(store, darkTheme, sizePx, keys) { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    LaunchedEffect(store, keys, darkTheme, sizePx) {
        glyphs = buildMap {
            for (key in keys) {
                val drawing = store.get(key) ?: continue
                put(key, PlaceArtRasterizer.renderDrawing(drawing, InkState.INKED, sizePx, darkTheme, ArtLod.GLYPH))
            }
        }
    }
    return glyphs
}

/**
 * Draws each pin as a small round marker with a generic attraction star. The size is in screen pixels (divided by [invZoom] inside
 * the zoomed transform), so markers keep the same size when the map is zoomed. The [selectedId] marker is drawn in [selectedFill].
 */
internal fun DrawScope.drawCollectedLandmarkPins(
    pins: List<Pair<CollectedLandmarkPin, Pair<Float, Float>>>,
    icon: Painter,
    invZoom: Float,
    fill: Color,
    selectedId: String?,
    selectedFill: Color,
    glyphs: Map<String, ImageBitmap> = emptyMap()
) {
    val radius = 5.dp.toPx() * invZoom
    val outline = 1.2.dp.toPx() * invZoom
    val glyph = radius * 1.3f
    pins.forEach { (pin, projected) ->
        val x = projected.first * size.width
        val y = projected.second * size.height
        val art = pin.artKey?.let { glyphs[it] }
        if (art != null) {
            val center = Offset(x, y)
            val artSide = 24.dp.toPx() * invZoom
            drawCircle(Color(0xFF182336), radius = artSide * 0.63f, center = center)
            drawCircle(if (pin.geoEntityId == selectedId) selectedFill else fill,
                radius = artSide * 0.63f, center = center, style = Stroke(width = outline))
            // The outer transform scales the map, so counter-scale the bitmap around
            // the geographic anchor to preserve its 24 dp screen size.
            withTransform({
                translate(x - artSide / 2f, y - artSide / 2f)
                scale(artSide / art.width, artSide / art.height, pivot = Offset.Zero)
            }) { drawImage(art) }
            return@forEach
        }
        drawCircle(Color.White, radius = radius + outline, center = Offset(x, y))
        drawCircle(if (pin.geoEntityId == selectedId) selectedFill else fill, radius = radius, center = Offset(x, y))
        translate(left = x - glyph / 2f, top = y - glyph / 2f) {
            with(icon) { draw(size = Size(glyph, glyph), colorFilter = ColorFilter.tint(Color.White)) }
        }
    }
}
