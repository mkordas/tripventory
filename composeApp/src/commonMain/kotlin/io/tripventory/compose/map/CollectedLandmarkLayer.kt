package io.tripventory.compose.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.dp
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.SightCatalogItemDto

/** One collected landmark on the map: a visited curated sight with known coordinates. Display only; it is not a visit by itself. */
internal data class CollectedLandmarkPin(
    val geoEntityId: String,
    val name: String,
    val category: CollectibleCategory,
    val latitude: Double,
    val longitude: Double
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

/** Pure projection of the same catalogue used for collection progress, including the offline copy. */
internal fun collectedLandmarkPins(sights: List<SightCatalogItemDto>): List<CollectedLandmarkPin> =
    sights.mapNotNull { sight ->
        if (!sight.visited) return@mapNotNull null
        val latitude = sight.latitude ?: return@mapNotNull null
        val longitude = sight.longitude ?: return@mapNotNull null
        if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return@mapNotNull null
        CollectedLandmarkPin(
            geoEntityId = sight.geoEntityId,
            name = sight.name,
            // Catalogue categories are intentionally coarse; the current map uses a generic attraction glyph.
            category = collectibleCategoryFor(sight.categoryCode, null),
            latitude = latitude,
            longitude = longitude
        )
    }.distinctBy { it.geoEntityId }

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
    selectedFill: Color
) {
    val radius = 5.dp.toPx() * invZoom
    val outline = 1.2.dp.toPx() * invZoom
    val glyph = radius * 1.3f
    pins.forEach { (pin, projected) ->
        val x = projected.first * size.width
        val y = projected.second * size.height
        drawCircle(Color.White, radius = radius + outline, center = Offset(x, y))
        drawCircle(if (pin.geoEntityId == selectedId) selectedFill else fill, radius = radius, center = Offset(x, y))
        translate(left = x - glyph / 2f, top = y - glyph / 2f) {
            with(icon) { draw(size = Size(glyph, glyph), colorFilter = ColorFilter.tint(Color.White)) }
        }
    }
}
