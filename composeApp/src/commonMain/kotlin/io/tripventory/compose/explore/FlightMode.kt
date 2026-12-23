package io.tripventory.compose.explore

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.explore.map.AtlasBasemap
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.rememberMapCameraState
import io.tripventory.compose.flight.journey.currentPreparedFlight
import io.tripventory.compose.flight.journey.restoreEstimate
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.compose.OneShotLocationRequest
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.shared.explore.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Instant

internal class WindowSession {
    var position by mutableStateOf<GeoPoint?>(null)
    var course by mutableStateOf<Double?>(null)
    var speed by mutableStateOf<Double?>(null)
    var height by mutableStateOf<Double?>(null)
    var selected by mutableStateOf<WindowView?>(null)
    var following by mutableStateOf(true)
    var estimated by mutableStateOf(false)
    var needsFix by mutableStateOf(false)
}

internal val LocalWindow = compositionLocalOf<WindowSession?> { null }

/** A map action, not an extra toolbar row; preserves compact search and result height. */
@Composable
internal fun FlightModeEntry(open: () -> Unit, content: @Composable () -> Unit) {
    val label = LocalUiStrings.current.text("flight_journey.flight_mode")
    IconButton(
        onClick = open,
        modifier = Modifier.size(48.dp).semantics { contentDescription = label }.testTag("explore-flight-mode"),
        content = content,
    )
}


internal fun io.tripventory.compose.explore.map.MapCameraState.frameWindow(point: GeoPoint, sight: GeoPoint?) {
    if (sight == null || Geodesic.distanceMeters(point, sight) < 100) {
        moveTo(point, 7.0)
    } else {
        fit(GeoBounds.fromPoints(listOf(point, sight)), padding = 72.dp)
        // Preserve the fitted midpoint and allow nearby sights to separate from the
        // location marker. At zoom 8 a 5 km baseline collapses into overlapping dots.
        if (zoom > 11.0) moveTo(center, 11.0)
    }
}

internal fun canReacquire(error: io.tripventory.compose.DeviceLocationError?): Boolean =
    error == null || error == io.tripventory.compose.DeviceLocationError.GPS_PROVIDER_UNAVAILABLE

private fun DeviceLocationSample.timeMs() = runCatching { Instant.parse(recordedAt).toEpochMilliseconds() }.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WindowPanel(
    session: WindowSession, request: OneShotLocationRequest, cache: OfflineReadCache, index: ExploreIndex?,
    move: (GeoPoint) -> Unit, open: (String) -> Unit, close: () -> Unit
) {
    val strings = LocalUiStrings.current
    fun label(key: String) = strings.text("flight_journey." + key)
    var preferred by remember(session) { mutableStateOf<WindowSide?>(null) }
    var retry by remember(session) { mutableIntStateOf(0) }
    LaunchedEffect(session, retry) {
        var previous: DeviceLocationSample? = null
        var hadFix = false
        session.needsFix = false
        while (true) {
            val pending = CompletableDeferred<OneShotLocationResult>()
            val cancel = request { pending.complete(it) }
            val result = try { withTimeoutOrNull(12_000L) { pending.await() } } finally { cancel() }
            val sample = result?.sample
            val point = sample?.let { GeoPoint(it.latitude, it.longitude) }
            val stamp = sample?.timeMs()
            if (sample == null || point == null || !point.isValid || stamp == null ||
                Clock.System.now().toEpochMilliseconds() - stamp !in -5000L..60000L ||
                sample.accuracyMeters !in 0.0..2000.0) {
                previous = null
                session.selected = null
                session.needsFix = true
                session.speed = null
                session.height = null
                val itinerary = cache.currentPreparedFlight()
                val estimate = itinerary?.restoreEstimate()?.currentPosition
                session.position = estimate?.let { GeoPoint(it.latitude, it.longitude) }
                session.course = estimate?.headingDegrees
                session.estimated = estimate != null
                // Never re-prompt on denied permission. Retry transient signal loss after a good fix.
                if (hadFix && canReacquire(result?.error)) {
                    delay(15_000L)
                    continue
                }
                if (itinerary != null && estimate != null) {
                    val arrival = Instant.parse(itinerary.scheduledArrivalUtc.orEmpty())
                    while (Clock.System.now() < arrival) {
                        delay(15_000L)
                        val next = cache.currentPreparedFlight()?.takeIf { it.flightId == itinerary.flightId }
                            ?.restoreEstimate()?.currentPosition ?: break
                        session.position = GeoPoint(next.latitude, next.longitude)
                        session.course = next.headingDegrees
                    }
                    session.position = null
                    session.estimated = false
                }
                break
            }
            session.needsFix = false
            hadFix = true
            val prior = previous
            val priorPoint = prior?.let { GeoPoint(it.latitude, it.longitude) }
            val dt = (stamp - (prior?.timeMs() ?: stamp)) / 1000.0
            val distance = priorPoint?.let { Geodesic.distanceMeters(it, point) } ?: 0.0
            val derived = if (priorPoint != null && dt in 3.0..90.0 &&
                distance > sample.accuracyMeters + prior.accuracyMeters && distance / dt in 30.0..380.0
            ) Geodesic.initialBearingDegrees(priorPoint, point) else null
            if (dt > 0 && distance > dt * 400 + sample.accuracyMeters + (prior?.accuracyMeters ?: 0.0)) {
                previous = null
                session.position = null
                session.selected = null
                delay(10_000L)
                continue
            }
            session.estimated = false
            session.speed = sample.speedMetersPerSecond?.takeIf { it in 30.0..380.0 } ?: derived?.let { distance / dt }
            session.course = derived ?: sample.headingDegrees?.takeIf { session.speed != null && it in 0.0..<360.0 }
            session.height = sample.altitudeMeters?.takeIf { it in 0.0..20000.0 }
            session.position = point
            previous = sample
            delay(15_000L)
        }
    }
    val point = session.position
    val choices = remember(index, point, session.course, session.speed, preferred, session.height) {
        if (point == null) emptyList() else index?.windowViews(point, session.course, session.speed, session.height, preferred.takeIf { session.course != null }).orEmpty()
    }
    var page by remember(preferred) { mutableIntStateOf(0) }
    val choice = choices.getOrNull(page) ?: choices.firstOrNull()
    SideEffect { session.selected = choice }
    LaunchedEffect(point, choice?.hit?.matchedPoint, session.following) {
        if (session.following && point != null) move(point)
    }
    ElevatedCard(modifier = Modifier.fillMaxWidth().testTag("flight-window-panel")) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                TextButton(onClick = close, modifier = Modifier.testTag("flight-window-close")) { Text(label("close")) }
                if (session.needsFix) {
                    TextButton(onClick = { retry++ }) { Text(label("retry")) }
                }
                if (point != null) {
                    TextButton(onClick = { session.following = !session.following },
                        modifier = Modifier.testTag("flight-window-follow")) {
                        Text(label(if (session.following) "free_map" else "center"))
                    }
                    listOf(null, WindowSide.LEFT, WindowSide.RIGHT).forEach { side ->
                        val key = side?.name?.lowercase() ?: "both"
                        FilterChip(enabled = side == null || session.course != null,
                            selected = preferred.takeIf { session.course != null } == side,
                            onClick = { preferred = side }, modifier = Modifier.testTag("flight-window-side-$key"),
                            label = { Text(label(key)) })
                    }
                }
            }
            if (session.estimated) Text(label("source_estimated"), style = MaterialTheme.typography.labelLarge)
            when {
                point == null -> Text(label(if (session.needsFix) "no_fix" else "locating"))
                choice == null -> Text(label(if (index == null) "no_catalogue" else "no_sights"))
                else -> {
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        TextButton(onClick = { open(choice.place.id) }, modifier = Modifier.weight(1f).testTag("flight-window-sight")) {
                            val minutes = choice.secondsToClosest?.takeIf { it in 60..600 }?.let { (it / 60.0).roundToInt() }
                            val eta = minutes?.let { " · ≈" + it + " min" }.orEmpty()
                            Column(Modifier.fillMaxWidth()) {
                                Text(choice.place.name, style = MaterialTheme.typography.titleMedium,
                                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(label(choice.side.name.lowercase()) + " · " +
                                    strings.decimal(choice.hit.distanceMeters / 1000, 0) + " km" + eta,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (choices.size > 1) TextButton(onClick = { page = (page + 1) % choices.size }) {
                            Text("${choices.indexOf(choice) + 1}/${choices.size}  " + label("next"))
                        }
                    }
                    Text(label("visibility"), style = MaterialTheme.typography.labelSmall)
                }
            }
            if (point != null) SolarStrip(point, session.height)
        }
    }
}

@Composable
internal fun SolarStrip(point: GeoPoint, height: Double? = null) {
    val strings = LocalUiStrings.current
    var minute by remember { mutableStateOf(Clock.System.now().toEpochMilliseconds() / 60000) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60000)
            minute = Clock.System.now().toEpochMilliseconds() / 60000
        }
    }
    val events = remember(point, height, minute) { horizonEvents(point, minute * 60000, height) }
    val text = events.joinToString("   ·   ") {
        strings.text(if (it.rising) "flight_journey.sunrise" else "flight_journey.sunset") +
            " " + Instant.fromEpochMilliseconds(it.epochMs).toString().substring(11, 16) +
            " UTC · " + it.bearing.roundToInt() + "°"
    }
    Text(text.ifEmpty { strings.text("flight_journey.no_sun") }, style = MaterialTheme.typography.labelMedium,
        modifier = Modifier.testTag("explore-solar-events"))
}

/** Independent, zero-network locator: local detail stays at the fitted scale while
 * the bundled regional outline explains where the observer is in the world. */
@Composable
internal fun WindowLocatorInset(
    session: WindowSession,
    territoryOptions: AtlasTerritoryOptions,
    countryNamesByIso3: Map<String, String>,
    modifier: Modifier = Modifier,
) {
    val position = session.position ?: return
    val camera = rememberMapCameraState(position, 3.0)
    val density = LocalDensity.current.density
    val strings = LocalUiStrings.current
    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.surface
    val country = session.selected?.place?.countryIso3.orEmpty().mapNotNull { countryNamesByIso3[it] }.joinToString(" · ")
    LaunchedEffect(position) { camera.moveTo(position, 3.0) }
    Surface(
        modifier = modifier.widthIn(max = 146.dp).testTag("flight-window-regional-map"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(12.dp),
    ) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Box(Modifier.width(130.dp).height(78.dp).clip(RoundedCornerShape(8.dp))
                .onSizeChanged { camera.updateViewport(it, density) }) {
                AtlasBasemap(camera, territoryOptions = territoryOptions, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.matchParentSize()) {
                    val projected = camera.project(position)
                    drawCircle(outline, 5.dp.toPx(), projected)
                    drawCircle(accent, 3.dp.toPx(), projected)
                }
            }
            Text(strings.text("flight_journey.window_regional_map"), style = MaterialTheme.typography.labelSmall)
            if (country.isNotBlank()) Text(country, style = MaterialTheme.typography.labelMedium,
                maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun WindowMarker(
    session: WindowSession, camera: io.tripventory.compose.explore.map.MapCameraState, modifier: Modifier
) {
    val point = session.position ?: return
    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.surface
    val attraction = MaterialTheme.colorScheme.tertiary
    Canvas(modifier) {
        val project = camera.projector()
        val here = project(point)
        session.selected?.let {
            val there = project(it.hit.matchedPoint)
            drawLine(accent, here, there, 2.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
            drawCircle(outline, 8.dp.toPx(), there)
            drawCircle(attraction, 6.dp.toPx(), there)
        }
        drawCircle(accent.copy(alpha = 0.2f), 18.dp.toPx(), here)
        val course = session.course
        if (course == null) {
            drawCircle(outline, 10.dp.toPx(), here)
            drawCircle(accent, 7.dp.toPx(), here)
        } else rotate(course.toFloat(), here) {
            val r = 14.dp.toPx()
            val arrow = Path().apply {
                moveTo(here.x, here.y - r)
                lineTo(here.x + r * 0.72f, here.y + r * 0.8f)
                lineTo(here.x, here.y + r * 0.48f)
                lineTo(here.x - r * 0.72f, here.y + r * 0.8f)
                close()
            }
            drawPath(arrow, outline, style = androidx.compose.ui.graphics.drawscope.Stroke(4.dp.toPx()))
            drawPath(arrow, accent)
        }
    }
}
