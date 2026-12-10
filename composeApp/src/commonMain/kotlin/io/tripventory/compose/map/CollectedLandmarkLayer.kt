package io.tripventory.compose.map

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.compose.icons.CollectibleEmblems
import io.tripventory.shared.api.EntityDetailDto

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
    val fromEntity = entityCategoryCode?.trim()?.uppercase()?.let { code ->
        CollectibleCategory.entries.firstOrNull { it.name == code }
    }
    return fromEntity ?: when (sightCategoryCode.trim().uppercase()) {
        "NATURAL" -> CollectibleCategory.NATIONAL_PARK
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
            longitude = longitude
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

/** One vector painter per emblem, created once per composition so the map only draws them. */
@Composable
internal fun rememberCollectibleEmblemPainters(): Map<CollectibleCategory, Painter> =
    CollectibleCategory.entries.associateWith { rememberVectorPainter(CollectibleEmblems.of(it)) }

/**
 * Draws each pin as a map marker: a teardrop whose tip sits exactly on the sight, with a white outline, a small ground shadow
 * under the tip, and the category emblem in white inside the head. Sizes are in screen pixels (divided by [invZoom] inside the
 * zoomed transform), so markers keep the same size when the map is zoomed in.
 */
internal fun DrawScope.drawCollectedLandmarkPins(
    pins: List<Pair<CollectedLandmarkPin, Pair<Float, Float>>>,
    painters: Map<CollectibleCategory, Painter>,
    invZoom: Float,
    fill: Color
) {
    val height = 28.dp.toPx() * invZoom
    val radius = height * 0.36f
    val outline = 1.5.dp.toPx() * invZoom
    pins.forEach { (pin, projected) ->
        val tipX = projected.first * size.width
        val tipY = projected.second * size.height
        val headY = tipY - height + radius
        // A soft shadow on the ground at the tip, so the marker reads as standing on the place.
        drawOval(
            Color.Black.copy(alpha = 0.28f),
            topLeft = Offset(tipX - radius * 0.7f, tipY - radius * 0.22f),
            size = Size(radius * 1.4f, radius * 0.44f)
        )
        val marker = Path().apply {
            moveTo(tipX, tipY)
            // Leave the tip along the tangent of the head, go around the head the long way, and come back to the tip.
            val start = 120.0 * PI / 180.0
            lineTo(tipX + radius * cos(start).toFloat(), headY + radius * sin(start).toFloat())
            arcTo(Rect(tipX - radius, headY - radius, tipX + radius, headY + radius), 120f, 300f, false)
            close()
        }
        drawPath(marker, color = fill)
        drawPath(marker, color = Color.White, style = Stroke(width = outline))
        val painter = painters[pin.category] ?: return@forEach
        val icon = radius * 1.15f
        translate(left = tipX - icon / 2f, top = headY - icon / 2f) {
            with(painter) { draw(size = Size(icon, icon), colorFilter = ColorFilter.tint(Color.White)) }
        }
    }
}
