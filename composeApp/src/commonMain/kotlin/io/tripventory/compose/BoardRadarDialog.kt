package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.flight.journey.JourneyCameraMode
import io.tripventory.compose.flight.journey.LiveFlightMapCanvas
import io.tripventory.compose.flight.journey.UiTextFlightJourney as Journey
import io.tripventory.compose.flight.journey.journeyBounds
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.shared.api.AirportBoardFlightDto
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.BoardRadarDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.LIVE_POSITION_FRESHNESS_SECONDS
import io.tripventory.shared.flight.journey.PositionSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.time.Clock
import kotlin.time.Instant

internal fun BoardRadarDto.positionSourceAt(now: Instant): PositionSource {
    val timestamp = observedAt?.let { runCatching { Instant.parse(it) }.getOrNull() }
        ?: return PositionSource.UNAVAILABLE
    if (timestamp > now || GeoCoordinate.fromNullable(latitude, longitude) == null) return PositionSource.UNAVAILABLE
    return if ((now - timestamp).inWholeSeconds <= LIVE_POSITION_FRESHNESS_SECONDS) PositionSource.LIVE_OBSERVED
    else PositionSource.LAST_KNOWN
}

@Composable
internal fun BoardRadarDialog(
    airport: AirportDirectoryItemDto, flight: AirportBoardFlightDto, departures: Boolean,
    api: AirportDirectoryApi?, dismiss: () -> Unit
) {
    val strings = LocalUiStrings.current
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val home = airport.iataCode ?: airport.icaoCode
    val from = if (departures) home else flight.otherAirportCode
    val to = if (departures) flight.otherAirportCode else home
    val route = "${from ?: "—"}  →  ${to ?: "—"}"
    val number = flight.flightNumber.uppercase().filterNot(Char::isWhitespace)
    val canQuery = api != null && from?.length == 3 && to?.length == 3 && number.matches(Regex("[A-Z0-9]{2,9}"))
    var snapshot by remember { mutableStateOf(BoardRadarDto()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    var mode by remember { mutableStateOf(JourneyCameraMode.FIT_ROUTE) }
    val foreground = rememberMotionAppLifecycle().current.inForeground
    val data = snapshot
    val status = boardStatusKey(data.status ?: flight.status)
    val ended = status in setOf(Journey.PHASE_LANDED, Journey.PHASE_CANCELLED)
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(foreground, data.observedAt) {
        while (foreground) {
            now = Clock.System.now()
            delay(15_000)
        }
    }
    val measured = data.positionSourceAt(now)
    val source = if (measured == PositionSource.LIVE_OBSERVED && (ended || failed || api == null))
        PositionSource.LAST_KNOWN else measured
    val following = mode == JourneyCameraMode.FOLLOW_AIRCRAFT
    LaunchedEffect(api, revision, foreground) {
        loading = false
        if (!canQuery || !foreground) return@LaunchedEffect
        loading = true
        try {
            val result = api.boardRadar(from, to, number, flight.scheduledDepartureUtc)
            failed = result?.refreshedAt == null
            if (result != null && (!failed || snapshot.refreshedAt == null)) snapshot = result
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            loading = false
        }
    }
    LaunchedEffect(following, revision, loading, foreground, api, data) {
        if (following && foreground && canQuery && !loading && !ended && data.automaticRefresh && !failed) {
            delay(60_000)
            revision++
        }
    }
    val focus = LocalFocusManager.current
    Dialog(onDismissRequest = { focus.clearFocus(force = true); dismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogFocus = LocalFocusManager.current
        Surface(Modifier.padding(12.dp).widthIn(max = 680.dp).fillMaxWidth().testTag("airport-board-radar"),
            shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(flight.flightNumber, Modifier.weight(1f), style = type.titleLarge, fontWeight = FontWeight.Bold)
                    IconButton(onClick = { dialogFocus.clearFocus(force = true); dismiss() }, modifier = Modifier.testTag("airport-radar-close")) {
                        Icon(Icons.Filled.Close, strings.text("common.dismiss"))
                    }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(listOfNotNull(flight.airlineName, data.aircraft, strings.text(status)).joinToString(" · "),
                        style = type.bodyMedium, color = colors.onSurfaceVariant)
                    Text(route, style = type.headlineSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                    flight.otherAirportName?.let { Text(it, style = type.bodyMedium) }
                    data.diversion?.let { Text("${strings.text(Journey.PHASE_DIVERTED)} → $it", color = colors.error) }
                    val dep = data.departureLocal ?: (if (departures) flight.estimatedTimeLocal ?: flight.scheduledTimeLocal else null) ?: flight.departureLocal
                    val arr = data.arrivalLocal ?: if (data.diversion != null) null else
                        (if (!departures) flight.estimatedTimeLocal ?: flight.scheduledTimeLocal else null) ?: flight.arrivalLocal
                    @Composable fun endpoint(code: String?, time: String?, gate: String?, local: Boolean) {
                        val line = listOfNotNull(
                            time?.let { strings.dateTime(it.replace(' ', 'T')) },
                            flight.terminal?.takeIf { local }?.let { "${strings.text(UiTextAviation.AIRPORT_TERMINAL)} $it" },
                            (gate ?: flight.gate?.takeIf { local })?.let { "${strings.text(UiTextAviation.AIRPORT_GATE)} $it" }
                        )
                        if (line.isNotEmpty()) Text((listOfNotNull(code) + line).joinToString(" · "), style = type.bodyMedium)
                    }
                    endpoint(from, dep, data.departureGate, departures)
                    endpoint(data.diversion ?: to, arr, data.arrivalGate, !departures && data.diversion == null)
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    if (data.origin != null && data.destination != null || source != PositionSource.UNAVAILABLE) {
                        BoardMap(data, source, mode, route) { mode = JourneyCameraMode.FREE_EXPLORE }
                    }
                    if (source != PositionSource.UNAVAILABLE) {
                        val live = source == PositionSource.LIVE_OBSERVED
                        Text(strings.text(if (live) Journey.SOURCE_LIVE else Journey.SOURCE_LAST_KNOWN) +
                            " · " + strings.dateTime(data.observedAt.orEmpty()) + " UTC", style = type.labelLarge,
                            color = if (live) TripventorySemanticColors.success else colors.onSurfaceVariant)
                        val telemetry = listOfNotNull(
                            data.altitudeMeters?.let { "${strings.text(Journey.ALTITUDE)} $it m" },
                            data.speedKmh?.let { "${strings.text(Journey.SPEED)} $it km/h" }
                        )
                        if (telemetry.isNotEmpty()) Text(telemetry.joinToString(" · "), style = type.bodySmall)
                    } else if (!loading) Text(strings.text("airport.board_no_position"), style = type.bodySmall)
                    if (mode != JourneyCameraMode.FIT_ROUTE || source != PositionSource.UNAVAILABLE && !ended) {
                        TextButton(onClick = {
                            mode = if (mode == JourneyCameraMode.FIT_ROUTE) JourneyCameraMode.FOLLOW_AIRCRAFT else JourneyCameraMode.FIT_ROUTE
                        }) {
                            val label = when {
                                mode != JourneyCameraMode.FIT_ROUTE -> Journey.FIT_ROUTE
                                data.automaticRefresh && !failed && canQuery -> Journey.FOLLOW
                                else -> "airport.board_position"
                            }
                            Text(strings.text(label))
                        }
                    }
                    if (!loading && (failed || !canQuery)) Text(strings.text("flight_journey.offline_status"), style = type.bodySmall,
                        color = TripventorySemanticColors.warning)
                    data.refreshedAt?.let {
                        Text(strings.text(UiTextAviation.AIRPORT_SOURCE_NOTE, "AeroDataBox", strings.dateTime(it) + " UTC"),
                            style = type.labelSmall, color = colors.onSurfaceVariant)
                    }
                    if (canQuery) OutlinedButton(onClick = { revision++ }, enabled = !loading,
                        modifier = Modifier.fillMaxWidth().testTag("airport-radar-refresh")) {
                        Text(strings.text("motion.editorial.refresh"))
                    }
                }
            }
        }
    }
}

@Composable
private fun BoardMap(data: BoardRadarDto, source: PositionSource, mode: JourneyCameraMode, route: String, onGesture: () -> Unit) {
    val camera = remember { MapCameraState(zoom = 2.5, preventRepeatedWorld = false) }
    val point = GeoCoordinate.fromNullable(data.latitude, data.longitude)?.takeUnless { source == PositionSource.UNAVAILABLE }
    val bounds = remember(data.origin, data.destination, data.actualDestination, point) {
        val start = data.origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val end = data.destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val arc = if (start != null && end != null) FlightRouteGeometry.greatCircle(start, end, maxStepDegrees = 2.0)
            else listOfNotNull(start, end)
        journeyBounds(arc, listOfNotNull(point, data.actualDestination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }))
    }
    LiveFlightMapCanvas(
        origin = data.origin, destination = data.destination.takeUnless { data.diversion != null && data.actualDestination == null },
        actualDestination = data.actualDestination,
        aircraftPosition = point, aircraftHeading = data.heading, flownSegments = emptyList(),
        routeBounds = bounds, positionSource = source, camera = camera, cameraMode = mode,
        showDayNight = false, utcEpochMs = null, reducedMotion = true, description = route,
        onUserGesture = onGesture, modifier = Modifier.fillMaxWidth().height(246.dp).clip(MaterialTheme.shapes.large)
    )
}
