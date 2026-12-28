package io.tripventory.compose

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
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
import kotlinx.coroutines.ensureActive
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
    api: AirportDirectoryApi?, expectedOwner: String? = null, canUseBoard: () -> Boolean = { true }, dismiss: () -> Unit
) {
    val strings = LocalUiStrings.current
    val type = MaterialTheme.typography
    val colors = MaterialTheme.colorScheme
    val home = airport.iataCode ?: airport.icaoCode
    val from = if (departures) home else flight.otherAirportCode
    val to = if (departures) flight.otherAirportCode else home
    val route = "${from ?: "—"}  →  ${to ?: "—"}"
    val number = flight.flightNumber.uppercase().filterNot(Char::isWhitespace)
    val canQuery = api != null && airport.lifecycleStatus == "ACTIVE" &&
        from?.matches(Regex("[A-Z0-9]{3}")) == true && to?.matches(Regex("[A-Z0-9]{3}")) == true && number.matches(Regex("[A-Z0-9]{2,9}"))
    val disconnected by OfflineMode.disconnected.collectAsState()
    val requestGate = remember { ExplicitBoardRequestGate() }
    val currentApi by rememberUpdatedState(api)
    val currentAuthority by rememberUpdatedState(canUseBoard)
    var open by remember { mutableStateOf(true) }
    fun close() { open = false; dismiss() }
    DisposableEffect(Unit) { onDispose { open = false } }
    var snapshot by remember { mutableStateOf(BoardRadarDto()) }
    var loading by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var revision by remember { mutableStateOf(0) }
    var automaticRevision by remember { mutableStateOf<Int?>(null) }
    var mode by remember { mutableStateOf(JourneyCameraMode.FIT_ROUTE) }
    val lifecycle = rememberMotionAppLifecycle()
    val foregroundFrame = lifecycle.current
    val foreground = foregroundFrame.inForeground
    val data = snapshot
    val status = boardStatusKey(data.status ?: flight.status)
    val ended = status in setOf(Journey.PHASE_LANDED, Journey.PHASE_CANCELLED)
    val diverted = status == Journey.PHASE_DIVERTED || data.diversion != null
    val actualArrivalCode = data.arrivalCode(to, diverted)
    var now by remember { mutableStateOf(Clock.System.now()) }
    LaunchedEffect(foreground, data.observedAt) {
        while (foreground) {
            now = Clock.System.now()
            delay(15_000)
        }
    }
    val measured = data.positionSourceAt(now)
    val source = if (measured == PositionSource.LIVE_OBSERVED && (ended || failed || api == null || disconnected || !foreground))
        PositionSource.LAST_KNOWN else measured
    val following = mode == JourneyCameraMode.FOLLOW_AIRCRAFT
    LaunchedEffect(api, revision, foregroundFrame, disconnected) {
        loading = false
        if (!requestGate.consume(revision, canQuery, lifecycle.canAdvance(foregroundFrame.pauseGeneration), OfflineMode.disconnected.value)) return@LaunchedEffect
        val requestRevision = revision
        val requestApi = requireNotNull(api)
        val automatic = automaticRevision == requestRevision
        fun current(): Boolean = open && revision == requestRevision && currentApi === requestApi &&
            currentAuthority() && !OfflineMode.disconnected.value && lifecycle.canAdvance(foregroundFrame.pauseGeneration) &&
            (!automatic || snapshot.allowsAutomatic(mode, failed, flight.status))
        loading = true
        try {
            val result = requestApi.boardRadarGuarded(requireNotNull(from), requireNotNull(to), number,
                flight.scheduledDepartureUtc, automatic = automatic, expectedOwner = expectedOwner, current = ::current)
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            if (!current()) return@LaunchedEffect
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
    LaunchedEffect(following, revision, loading, foregroundFrame, disconnected, api, data) {
        if (following && foreground && !disconnected && canQuery && !loading && !ended && data.automaticRefresh && !failed) {
            val scheduledRevision = revision
            delay(60_000)
            if (open && revision == scheduledRevision && currentApi === api && currentAuthority() &&
                !loading && snapshot.allowsAutomatic(mode, failed, flight.status) &&
                !OfflineMode.disconnected.value && lifecycle.canAdvance(foregroundFrame.pauseGeneration)) {
                automaticRevision = revision + 1
                revision++
            }
        }
    }
    val focus = LocalFocusManager.current
    // This dialog is opened from the app's SelectionContainer, but its layout
    // has a different root on Web. Never register its selectable labels with
    // the parent selection registrar (a desktop click can otherwise throw
    // "layouts are not part of the same hierarchy").
    DisableSelection { Dialog(onDismissRequest = { focus.clearFocus(force = true); close() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        val dialogFocus = LocalFocusManager.current
        Surface(Modifier.padding(12.dp).widthIn(max = 680.dp).fillMaxWidth().testTag("airport-board-radar"),
            shape = MaterialTheme.shapes.extraLarge, color = colors.surfaceContainer) {
            BoardRadarFrame(
                title = flight.flightNumber,
                onClose = { dialogFocus.clearFocus(force = true); close() },
                showRefresh = canQuery,
                refreshEnabled = !loading && foreground && !disconnected,
                onRefresh = { automaticRevision = null; revision++ },
            ) {
                Text(listOfNotNull(flight.airlineName, data.aircraft, strings.text(status)).joinToString(" · "),
                    style = type.bodyMedium, color = colors.onSurfaceVariant)
                Text(route, style = type.headlineSmall, fontWeight = FontWeight.Bold, color = colors.primary)
                flight.otherAirportName?.let { Text(it, style = type.bodyMedium) }
                if (diverted) Text("${strings.text(Journey.PHASE_DIVERTED)} → ${actualArrivalCode ?: strings.text(UiTextAviation.AIRPORT_UNKNOWN)}", color = colors.error)
                val dep = data.departureLocal ?: (if (departures) flight.estimatedTimeLocal ?: flight.scheduledTimeLocal else null) ?: flight.departureLocal
                val arr = if (diverted) data.arrivalLocal.takeIf { actualArrivalCode != null } else data.arrivalLocal ?:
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
                endpoint(actualArrivalCode, arr, data.arrivalGate.takeIf { actualArrivalCode != null }, !departures && !diverted)
                if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (data.origin != null && data.destination != null || source != PositionSource.UNAVAILABLE) {
                    BoardMap(data, source, mode, route, diverted) { mode = JourneyCameraMode.FREE_EXPLORE }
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
                if (!loading && (failed || !canQuery || disconnected)) Text(strings.text("flight_journey.offline_status"), style = type.bodySmall,
                    color = TripventorySemanticColors.warning)
                data.sourceCode?.takeIf { it.isNotBlank() }?.let { sourceCode ->
                    data.refreshedAt?.let {
                        Text(strings.text(UiTextAviation.AIRPORT_SOURCE_NOTE, sourceCode, strings.dateTime(it) + " UTC"),
                            style = type.labelSmall, color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    } }
}

/** Keep the deliberate refresh outside the scroll/gesture area on every screen size. */
@Composable
internal fun BoardRadarFrame(
    title: String,
    onClose: () -> Unit,
    showRefresh: Boolean,
    refreshEnabled: Boolean,
    onRefresh: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    val strings = LocalUiStrings.current
    Column(Modifier.padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose, modifier = Modifier.size(48.dp).testTag("airport-radar-close")) {
                Icon(Icons.Filled.Close, strings.text("common.dismiss"))
            }
        }
        Box(Modifier.weight(1f, fill = false).fillMaxWidth().testTag("airport-radar-content")) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
        if (showRefresh) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onRefresh, enabled = refreshEnabled,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("airport-radar-refresh")) {
                Text(strings.text("motion.editorial.refresh"))
            }
        }
    }
}

internal fun BoardRadarDto.mapDestination(diverted: Boolean) = destination.takeUnless { diverted && actualDestination == null }

/** Only a verified physical arrival can carry the provider's diverted clock or gate. */
internal fun BoardRadarDto.arrivalCode(planned: String?, diverted: Boolean): String? =
    if (diverted) actualDestination?.iataCode else planned

internal fun BoardRadarDto.allowsAutomatic(mode: JourneyCameraMode, failed: Boolean, fallbackStatus: String?): Boolean =
    mode == JourneyCameraMode.FOLLOW_AIRCRAFT && !failed && automaticRefresh &&
        boardStatusKey(status ?: fallbackStatus) !in setOf(Journey.PHASE_LANDED, Journey.PHASE_CANCELLED)

@Composable
private fun BoardMap(data: BoardRadarDto, source: PositionSource, mode: JourneyCameraMode, route: String, diverted: Boolean, onGesture: () -> Unit) {
    val camera = remember { MapCameraState(zoom = 2.5, preventRepeatedWorld = false) }
    val point = GeoCoordinate.fromNullable(data.latitude, data.longitude)?.takeUnless { source == PositionSource.UNAVAILABLE }
    val destination = data.mapDestination(diverted)
    val bounds = remember(data.origin, destination, data.actualDestination, point) {
        val start = data.origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val end = (data.actualDestination ?: destination)?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val arc = if (start != null && end != null) FlightRouteGeometry.greatCircle(start, end, maxStepDegrees = 2.0)
            else listOfNotNull(start, end)
        val scheduled = destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        val plannedArc = if (data.actualDestination != null && start != null && scheduled != null)
            FlightRouteGeometry.greatCircle(start, scheduled, maxStepDegrees = 2.0) else emptyList()
        journeyBounds(arc + plannedArc, listOfNotNull(point, scheduled))
    }
    LiveFlightMapCanvas(
        origin = data.origin, destination = destination,
        actualDestination = data.actualDestination,
        aircraftPosition = point, aircraftHeading = data.heading, flownSegments = emptyList(),
        routeBounds = bounds, positionSource = source, camera = camera, cameraMode = mode,
        showDayNight = false, utcEpochMs = null, reducedMotion = true, description = route,
        onUserGesture = onGesture, modifier = Modifier.fillMaxWidth().height(246.dp).clip(MaterialTheme.shapes.large)
    )
}
