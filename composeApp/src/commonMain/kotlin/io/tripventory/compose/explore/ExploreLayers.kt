package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.WonderDensityCell

/** A non-counting curated city marker, loaded independently from the attraction index (OD-11). */
internal data class ExploreCityPoint(
    val id: String,
    val name: String,
    val point: GeoPoint,
)

/** A non-counting active IATA airport marker, read directly from the existing airport catalogue. */
internal data class ExploreAirportPoint(
    val id: String,
    val iataCode: String,
    val name: String,
    val point: GeoPoint,
)

/** Selects only direct catalogue facts: active IATA airports with valid coordinates. No city is inferred. */
internal fun commercialAirportPoints(airports: List<AirportSnapshotEntryDto>): List<ExploreAirportPoint> =
    airports.asSequence()
        .filter { it.lifecycleStatus == "ACTIVE" && !it.isVaulted }
        .filter { it.iataCode.matches(Regex("[A-Z0-9]{3}")) }
        .mapNotNull { airport ->
            val latitude = airport.latitude
            val longitude = airport.longitude
            val point = if (latitude != null && longitude != null) GeoPoint(latitude, longitude) else null
            point?.takeIf { it.isValid }?.let {
                ExploreAirportPoint(airport.geoEntityId, airport.iataCode, airport.name, it)
            }
        }
        .sortedWith(compareBy({ it.iataCode }, { it.id }))
        .toList()

/** Optional city context; it is off by default and never affects attraction counts or progress. */
@Composable
internal fun ExploreLayers(
    cityCount: Int?,
    cityLayerVisible: Boolean,
    onToggleCities: (Boolean) -> Unit,
    densityVisible: Boolean,
    zoom: Int,
    onToggleDensity: (Boolean) -> Unit,
    airportCount: Int?,
    airportLayerVisible: Boolean,
    airportLoading: Boolean = false,
    airportUnavailable: Boolean = false,
    onToggleAirports: (Boolean) -> Unit,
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
    FilterChip(
        selected = densityVisible,
        onClick = { onToggleDensity(!densityVisible) },
        label = { Text(strings.text(UiTextWorld.EXPLORE_LAYER_DENSITY, zoom)) },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-layer-density"),
    )
    val airportLabel = strings.text(UiTextWorld.EXPLORE_LAYER_AIRPORTS)
    FilterChip(
        selected = airportLayerVisible,
        onClick = { onToggleAirports(!airportLayerVisible) },
        label = {
            Text(when {
                !airportLayerVisible -> airportLabel
                airportCount != null -> "$airportLabel · $airportCount"
                airportLoading -> "$airportLabel · ${strings.text(io.tripventory.compose.UiText.STATE_LOADING)}"
                airportUnavailable -> strings.text(UiTextWorld.EXPLORE_LAYER_AIRPORTS_UNAVAILABLE)
                else -> airportLabel
            })
        },
        modifier = modifier.heightIn(min = 48.dp).testTag("explore-layer-airports"),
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

/** Draws non-counting commercial airport circles independently from attraction nodes. */
@Composable
internal fun ExploreAirportLayer(
    camera: MapCameraState,
    points: List<ExploreAirportPoint>,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val description = strings.text(UiTextWorld.EXPLORE_LAYER_AIRPORTS_DESCRIPTION, points.size)
    val dot = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(
        modifier = modifier
            .fillMaxSize()
            .testTag("explore-airport-layer")
            .semantics { contentDescription = description },
    ) {
        points.forEach { airport ->
            val position = camera.project(airport.point)
            if (position.x < -12f || position.x > size.width + 12f) return@forEach
            if (position.y < -12f || position.y > size.height + 12f) return@forEach
            // At overview zoom thousands of airports are context, not primary markers.
            val radius = when {
                camera.integerZoom <= 2 -> 1.5f
                camera.integerZoom <= 4 -> 3f
                else -> 4.5f
            }
            if (camera.integerZoom > 2) {
                drawCircle(outline, radius = radius + 1.5f, center = position, style = Stroke(width = 2f))
            }
            drawCircle(dot.copy(alpha = if (camera.integerZoom <= 2) 0.65f else 0.9f), radius = radius, center = position, style = Fill)
        }
    }
}

/** Positive densities smaller than the display precision must not be shown as zero. */
internal fun densityDisplayRate(rate: Double, strings: io.tripventory.compose.UiStrings): String =
    if (rate > 0.0 && rate < 0.01) "<${strings.decimal(0.01, 2)}" else strings.decimal(rate, 2)

/** Clamp complete labels to the viewport, then suppress collisions without altering density counts. */
internal fun densityLabelBounds(
    x: Int,
    y: Int,
    label: IntSize,
    viewport: IntSize,
    occupied: List<IntRect>,
    gap: Int,
): IntRect? {
    if (label.width > viewport.width || label.height > viewport.height) return null
    val left = (x - label.width / 2).coerceIn(0, viewport.width - label.width)
    val top = (y - label.height / 2).coerceIn(0, viewport.height - label.height)
    val bounds = IntRect(left, top, left + label.width, top + label.height)
    if (occupied.any {
        bounds.left < it.right + gap && bounds.right + gap > it.left &&
            bounds.top < it.bottom + gap && bounds.bottom + gap > it.top
    }) return null
    return bounds
}

/** Labels each exact count with the same fixed cell's area-normalized density. */
@Composable
internal fun ExploreDensityLayer(
    camera: MapCameraState,
    cells: List<WonderDensityCell>,
    modifier: Modifier = Modifier,
    obstructions: List<Rect> = emptyList(),
) {
    val strings = LocalUiStrings.current
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .testTag("explore-density-layer")
            .semantics {
                contentDescription = strings.text(UiTextWorld.EXPLORE_LAYER_DENSITY, camera.integerZoom)
            },
    ) {
        // Keep the most populated cells first when edge clamping or increased
        // text scale would otherwise make adjacent labels overlap.
        val visible = cells.sortedWith(compareByDescending<WonderDensityCell> { it.count }.thenBy { it.key })
            .map { it to camera.project(it.anchor) }
            .filter { (_, p) ->
                p.x in 0f..constraints.maxWidth.toFloat() && p.y in 0f..constraints.maxHeight.toFloat()
            }
        Layout(
            content = {
                visible.forEach { (cell, _) ->
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    ) {
                        Text(
                            text = strings.text(
                                UiTextWorld.EXPLORE_LAYER_DENSITY_CELL,
                                cell.count,
                                densityDisplayRate(cell.placesPerThousandSquareKm, strings),
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.widthIn(max = 108.dp).padding(horizontal = 6.dp, vertical = 3.dp),
                        )
                    }
                }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val viewport = IntSize(constraints.maxWidth, constraints.maxHeight)
            val gap = 4.dp.roundToPx()
            val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
            layout(viewport.width, viewport.height) {
                val occupied = obstructions.map {
                    IntRect(it.left.roundToInt(), it.top.roundToInt(), it.right.roundToInt(), it.bottom.roundToInt())
                }.toMutableList()
                placeables.forEachIndexed { index, placeable ->
                    val (_, position) = visible[index]
                    val bounds = densityLabelBounds(
                        position.x.roundToInt(), position.y.roundToInt(),
                        IntSize(placeable.width, placeable.height), viewport, occupied, gap,
                    ) ?: return@forEachIndexed
                    occupied += bounds
                    placeable.place(bounds.left, bounds.top)
                }
            }
        }
    }
}
