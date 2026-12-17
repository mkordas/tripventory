package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.explore.GeoPoint

/** A non-counting curated city marker, loaded independently from the attraction index (OD-11). */
internal data class ExploreCityPoint(
    val id: String,
    val name: String,
    val point: GeoPoint,
)

/** Optional city context; it is off by default and never affects attraction counts or progress. */
@Composable
internal fun ExploreLayers(
    cityCount: Int?,
    cityLayerVisible: Boolean,
    onToggleCities: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val label = strings.text(UiTextWorld.EXPLORE_LAYER_CITIES)
    FilterChip(
        selected = cityLayerVisible,
        onClick = { onToggleCities(!cityLayerVisible) },
        label = { Text(if (cityLayerVisible && cityCount != null) "$label · $cityCount" else label) },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-layer-cities"),
    )
}

/** Draws only visible curated city dots; the overlay never consumes map gestures or counts a place twice. */
@Composable
internal fun ExploreCityLayer(
    camera: MapCameraState,
    points: List<ExploreCityPoint>,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val description = strings.text(UiTextWorld.EXPLORE_LAYER_CITIES_DESCRIPTION, points.size)
    val dot = MaterialTheme.colorScheme.tertiary
    val outline = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("explore-city-layer")
            .semantics { contentDescription = description },
    ) {
        points.forEach { city ->
            val position = camera.project(city.point)
            if (position.x < -16f || position.x > size.width + 16f) return@forEach
            if (position.y < -16f || position.y > size.height + 16f) return@forEach
            drawLine(outline, position + Offset(-4f, -4f), position + Offset(4f, 4f), strokeWidth = 7f, cap = StrokeCap.Round)
            drawLine(outline, position + Offset(-4f, 4f), position + Offset(4f, -4f), strokeWidth = 7f, cap = StrokeCap.Round)
            drawLine(dot, position + Offset(-3f, -3f), position + Offset(3f, 3f), strokeWidth = 4f, cap = StrokeCap.Round)
            drawLine(dot, position + Offset(-3f, 3f), position + Offset(3f, -3f), strokeWidth = 4f, cap = StrokeCap.Round)
        }
    }
}
