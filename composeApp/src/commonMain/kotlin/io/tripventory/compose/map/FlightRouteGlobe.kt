package io.tripventory.compose.map

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.radarGlobeFocus
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.flight.journey.GlobeControl
import io.tripventory.compose.flight.journey.GlobeStyleMenu
import io.tripventory.compose.flight.journey.JourneyGlobeIcons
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
            IconButton({ onZoom(1 / 1.4) }, Modifier.size(48.dp).testTag("$tag-out"), enabled = canZoomOut) {
                Icon(TripventoryIcons.Remove, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_OUT))
            }
            IconButton(reset, Modifier.size(48.dp).testTag("$tag-fit")) {
                Icon(TripventoryIcons.CenterFocusStrong, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_RESET), Modifier.size(19.dp))
            }
            IconButton({ onZoom(1.4) }, Modifier.size(48.dp).testTag("$tag-in"), enabled = canZoomIn) {
                Icon(Icons.Filled.Add, strings.text(UiTextWorld.COUNTRY_MAP_ZOOM_IN))
            }
        }
    }
}

/** Keep the flat map estimate, joining its paired date-line points on the globe. */
internal fun flightRouteGlobeScene(map: FlightRouteMap, flagOf: (String) -> GlobeFlag? = { null }): GlobeScene {
    val markers = linkedMapOf<String, GlobeMarker>()
    val lines = map.routes.mapNotNull { route ->
        val from = map.airports[route.originIata] ?: return@mapNotNull null
        val to = map.airports[route.destinationIata] ?: return@mapNotNull null
        val points = route.segments.flatMapIndexed { index, segment ->
            if (index == 0) segment else segment.drop(1)
        }.ifEmpty { FlightRouteGeometry.greatCircle(from, to) }
        markers.getOrPut(route.originIata) {
            GlobeMarker(GlobeVector.of(from), GlobeMarkerKind.ORIGIN, route.originIata, flagOf(route.originIata))
        }
        markers[route.destinationIata] = GlobeMarker(GlobeVector.of(to), GlobeMarkerKind.DESTINATION,
            route.destinationIata, flagOf(route.destinationIata))
        GlobeRoute(points.map(GlobeVector::of), GlobeRouteKind.ESTIMATED)
    }
    return GlobeScene(lines, markers.values.toList())
}

@Composable
internal fun FlightRouteGlobe(map: FlightRouteMap, description: String, countries: Map<String, String> = emptyMap(), radarScene: GlobeScene? = null, close: () -> Unit) {
    val strings = LocalUiStrings.current
    val look = LocalGlobeLook.current ?: remember { GlobeLook() }
    val flags = rememberGlobeFlags(countries.values.toSet())
    val scene = radarScene ?: remember(map, flags, look.flags) { flightRouteGlobeScene(map) { code -> if (look.flags) countries[code]?.let(flags::get) else null } }
    val focus = remember(scene) {
        if (radarScene == null) scene.routes.flatMap { it.points } else radarGlobeFocus(scene)
    }
    val camera = remember(map) { GlobeCameraState() }
    var mode by remember(map) { mutableStateOf(GlobeCameraMode.FIT) }
    var imageryAvailable by remember { mutableStateOf(true) }
    val style = if (imageryAvailable) look.style ?: GlobeStyle.SATELLITE else GlobeStyle.ATLAS
    // The dialog has its own layout root; inside the app-wide SelectionContainer a mouse press on Web never opens its menu.
    DisableSelection { Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().testTag("flight-route-globe"), color = style.palette.space) {
            Box(Modifier.fillMaxSize().safeDrawingPadding()) {
                GlobeCanvas(
                    scene, camera, mode, focus, description,
                    easeAircraft = radarScene == null,
                    modifier = Modifier.fillMaxSize().testTag("flight-globe-canvas"),
                    insets = PaddingValues(start = 16.dp, end = 16.dp, top = 72.dp, bottom = 84.dp),
                    style = style,
                    onStyleUnavailable = { imageryAvailable = false },
                    onUserMove = { mode = GlobeCameraMode.FREE },
                )
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(description, Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.titleLarge, color = style.palette.type)
                    FilledTonalIconButton(close, Modifier.testTag("flight-globe-close")) {
                        Icon(Icons.Filled.Close, strings.text(UiTextAviation.FLIGHTD_CLOSE))
                    }
                }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (imageryAvailable) GlobeStyleMenu(style, { look.style = it }, strings, "flight-globe-style")
                        if (flags.isNotEmpty()) GlobeControl(JourneyGlobeIcons.Flag, strings.text(UiTextFlightJourney.FLAGS), "flight-globe-flags", look.flags) { look.flags = !look.flags }
                    }
                    FlightMapZoom("flight-globe-zoom",
                        onZoom = { if (camera.zoom(it)) mode = GlobeCameraMode.FREE },
                        reset = { mode = GlobeCameraMode.FIT })
                }
            }
        }
    } }
}
