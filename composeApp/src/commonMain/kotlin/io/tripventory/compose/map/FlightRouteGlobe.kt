package io.tripventory.compose.map

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.globe.*
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.FlightRouteMap

@Composable
internal fun FlightMapZoom(
    tag: String, onZoom: (Double) -> Unit, reset: () -> Unit, modifier: Modifier = Modifier,
    canZoomOut: Boolean = true, canZoomIn: Boolean = true,
) {
    val strings = LocalUiStrings.current
    Surface(modifier, shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = .94f)) {
        Row {
            IconButton({ onZoom(1 / 1.4) }, Modifier.size(44.dp).testTag("$tag-out"), enabled = canZoomOut) {
                Icon(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT))
            }
            IconButton(reset, Modifier.size(44.dp).testTag("$tag-fit")) {
                Icon(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), Modifier.size(19.dp))
            }
            IconButton({ onZoom(1.4) }, Modifier.size(44.dp).testTag("$tag-in"), enabled = canZoomIn) {
                Icon(Icons.Filled.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN))
            }
        }
    }
}

/** Keep the flat map estimate, joining its paired date-line points on the globe. */
internal fun flightRouteGlobeScene(map: FlightRouteMap): GlobeScene {
    val route = map.routes.single()
    val from = map.airports.getValue(route.originIata)
    val to = map.airports.getValue(route.destinationIata)
    val points = route.segments.flatMapIndexed { index, segment ->
        if (index == 0) segment else segment.drop(1)
    }.ifEmpty { FlightRouteGeometry.greatCircle(from, to) }
    return GlobeScene(
        routes = listOf(GlobeRoute(points.map(GlobeVector::of), GlobeRouteKind.ESTIMATED)),
        markers = listOf(
            GlobeMarker(GlobeVector.of(from), GlobeMarkerKind.ORIGIN, route.originIata),
            GlobeMarker(GlobeVector.of(to), GlobeMarkerKind.DESTINATION, route.destinationIata),
        ),
    )
}

@Composable
internal fun FlightRouteGlobe(map: FlightRouteMap, description: String, close: () -> Unit) {
    val strings = LocalUiStrings.current
    val scene = remember(map) { flightRouteGlobeScene(map) }
    val camera = remember(map) { GlobeCameraState() }
    var mode by remember(map) { mutableStateOf(GlobeCameraMode.FIT) }
    var style by remember { mutableStateOf(GlobeStyle.SATELLITE) }
    var imageryAvailable by remember { mutableStateOf(true) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("flight-route-globe"), color = globePalette().space) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                GlobeCanvas(
                    scene, camera, mode, scene.routes.single().points, description,
                    modifier = Modifier.fillMaxSize().testTag("flight-globe-canvas"),
                    insets = PaddingValues(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 84.dp),
                    style = style,
                    onStyleUnavailable = { style = GlobeStyle.ATLAS; imageryAvailable = false },
                    onUserMove = { mode = GlobeCameraMode.FREE },
                )
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(description, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge)
                    FilledTonalIconButton(close, Modifier.testTag("flight-globe-close")) {
                        Icon(Icons.Filled.Close, strings.text(UiTextAviation.FLIGHTD_CLOSE))
                    }
                }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (imageryAvailable) {
                        val atlas = style == GlobeStyle.ATLAS
                        FilledTonalButton(
                            onClick = { style = if (atlas) GlobeStyle.SATELLITE else GlobeStyle.ATLAS },
                            modifier = Modifier.weight(1f, fill = false).testTag("flight-globe-style"),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        ) {
                            Text(strings.text(if (atlas) UiTextFlightJourney.STYLE_SHORT_SATELLITE else UiTextFlightJourney.STYLE_SHORT_ATLAS))
                        }
                    }
                    FlightMapZoom("flight-globe-zoom",
                        onZoom = { if (camera.zoom(it)) mode = GlobeCameraMode.FREE },
                        reset = { mode = GlobeCameraMode.FIT })
                }
            }
        }
    }
}
