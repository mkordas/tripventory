package io.tripventory.compose.explore

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.OneShotLocationRequest
import io.tripventory.compose.OneShotLocationResult
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.explore.map.AtlasBasemap
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.rememberMapCameraState
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.compose.flight.journey.currentPreparedFlight
import io.tripventory.compose.flight.journey.restoreEstimate
import io.tripventory.shared.explore.*
import io.tripventory.shared.flight.preview.HandoffRoute
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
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

internal fun MapCameraState.frameWindow(point: GeoPoint, sight: GeoPoint?) {
    if (sight == null || Geodesic.distanceMeters(point, sight) < 100) {
        moveTo(point, 7.0)
    } else {
        fit(GeoBounds.fromPoints(listOf(point, sight)), padding = 72.dp)
        // Preserve the fitted midpoint and allow nearby sights to separate from the
        // location marker. At zoom 8 a 5 km baseline collapses into overlapping dots.
        if (zoom > 11.0) moveTo(center, 11.0)
    }
}

internal fun canReacquire(error: DeviceLocationError?): Boolean =
    error == null || error == DeviceLocationError.GPS_PROVIDER_UNAVAILABLE

private fun DeviceLocationSample.timeMs() = runCatching { Instant.parse(recordedAt).toEpochMilliseconds() }.getOrNull()

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun WindowPanel(
    session: WindowSession, request: OneShotLocationRequest, cache: OfflineReadCache, index: ExploreIndex?,
    move: (GeoPoint) -> Unit, open: (String) -> Unit, close: () -> Unit,
    handoffSource: (suspend () -> List<HandoffRoute>)? = null,
) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    fun label(key: String) = strings.text("flight_journey." + key)
    var preferred by remember(session) { mutableStateOf<WindowSide?>(null) }
    var retry by remember(session) { mutableIntStateOf(0) }
    val privateFrame = io.tripventory.compose.privateHistoryFrame(cache, handoffPrivateScopes)
    var estimateStamp by remember(session, cache) { mutableStateOf<PrivateReadRevocations?>(null) }
    var estimateFlightId by remember(session, cache) { mutableStateOf<String?>(null) }
    var estimatePackGeneration by remember(session, cache) { mutableStateOf<Long?>(null) }
    val packAccess = cache.flightPackAccess.collectAsState().value
    val estimateFrame = io.tripventory.compose.privateHistoryFrame(cache,
        listOfNotNull(estimateFlightId?.let { OfflineReadCache.flightJourneyReadScope(it) }))
    fun estimateCurrent(): Boolean {
        val stamp = estimateStamp ?: return false
        val id = estimateFlightId ?: return false
        return cache.flightPackAccess.value.allowed && cache.flightPackAccess.value.generation == estimatePackGeneration &&
            handoffFlightReadCurrent(cache, stamp, id)
    }
    LaunchedEffect(session, cache, privateFrame.key, privateFrame.denied, estimateFrame.key, packAccess) {
        if (session.estimated && !estimateCurrent()) {
            session.position = null
            session.course = null
            session.selected = null
            session.estimated = false
            estimateStamp = null
            estimateFlightId = null
            estimatePackGeneration = null
        }
    }
    LaunchedEffect(session, cache, retry) {
        var previous: DeviceLocationSample? = null
        var hadFix = false
        var firstAttempt = true
        session.needsFix = false
        while (true) {
            val pending = CompletableDeferred<OneShotLocationResult>()
            val cancel = request { pending.complete(it) }
            // Give the first call generous time for OS permission prompts before timing out.
            val timeoutMs = if (firstAttempt) 60_000L else 12_000L
            firstAttempt = false
            val result = try { withTimeoutOrNull(timeoutMs) { pending.await() } } finally { cancel() }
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
                val historyStamp = cache.privateReadRevocations.value
                val generation = cache.flightPackAccess.value.generation
                val itinerary = if (handoffReadCurrent(cache, historyStamp)) cache.currentPreparedFlight() else null
                val estimate = itinerary?.let { route ->
                    route.restoreEstimate()?.currentPosition?.takeIf {
                        handoffFlightReadCurrent(cache, historyStamp, route.flightId) &&
                            cache.flightPackAccess.value.allowed && cache.flightPackAccess.value.generation == generation
                    }
                }
                estimateStamp = historyStamp.takeIf { estimate != null }
                estimateFlightId = itinerary?.flightId?.takeIf { estimate != null }
                estimatePackGeneration = generation.takeIf { estimate != null }
                session.position = estimate?.let { GeoPoint(it.latitude, it.longitude) }
                session.course = estimate?.headingDegrees
                session.estimated = estimate != null
                // Never re-prompt on denied permission. Retry transient signal loss after a good fix.
                if (hadFix && canReacquire(result?.error)) {
                    delay(15_000L)
                    continue
                }
                val arrival = itinerary?.let {
                    (it.revisedArrivalUtc ?: it.scheduledArrivalUtc)
                        ?.takeIf(String::isNotBlank)
                        ?.let { iso -> runCatching { Instant.parse(iso) }.getOrNull() }
                }
                if (itinerary != null && estimate != null && arrival != null) {
                    while (Clock.System.now() < arrival) {
                        delay(15_000L)
                        if (!estimateCurrent()) break
                        val next = cache.currentPreparedFlight()?.takeIf { it.flightId == itinerary.flightId }
                            ?.restoreEstimate()?.currentPosition
                            ?.takeIf { estimateCurrent() } ?: break
                        session.position = GeoPoint(next.latitude, next.longitude)
                        session.course = next.headingDegrees
                    }
                    session.position = null
                    session.estimated = false
                }
                break
            }
            val prior = previous
            val priorStamp = prior?.timeMs()
            val dt = if (priorStamp != null) (stamp - priorStamp) / 1000.0 else 0.0
            // Ignore out-of-order cached fixes older than or identical to the previous accepted sample.
            if (prior != null && priorStamp != null && dt <= 0.0) {
                delay(10_000L)
                continue
            }
            session.needsFix = false
            hadFix = true
            val priorPoint = prior?.let { GeoPoint(it.latitude, it.longitude) }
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
    // A changed access/history/catalogue key invalidates the consented route synchronously.
    // Neither a cancelled load nor an expired itinerary can publish a stale choice.
    val handoffLoadStamp = cache.privateReadRevocations.value
    val latestHandoffSource by rememberUpdatedState(handoffSource)
    var handoffProjection by remember(session, cache, handoffSource, privateFrame.key, privateFrame.denied, packAccess) {
        mutableStateOf<HandoffProjection?>(null)
    }
    var handoffChosen by remember(session, cache, handoffSource, privateFrame.key, privateFrame.denied, packAccess) { mutableStateOf<HandoffRoute?>(null) }
    LaunchedEffect(session, cache, handoffSource, privateFrame.key, privateFrame.denied, packAccess) {
        handoffProjection = handoffSource?.takeUnless { privateFrame.denied }?.let { source ->
            io.tripventory.compose.cancellableRunCatching {
                loadHandoffProjection(cache, handoffLoadStamp, source)
            }.getOrNull()
        }
        while (true) {
            val projection = handoffProjection ?: break
            val now = Clock.System.now()
            val routes = projection.visible(cache, now)
            if (routes.isEmpty()) {
                handoffProjection = null
                handoffChosen = null
                break
            }
            if (routes != projection.routes) handoffProjection = projection.copy(routes = routes)
            handoffChosen?.let { if (it !in routes) handoffChosen = null }
            val earliest = routes.minOf { it.input.utcBounds!!.arrivalUtc.toEpochMilliseconds() }
            delay((earliest - now.toEpochMilliseconds()).coerceIn(1L, 60_000L))
        }
    }
    val point = session.position.takeUnless {
        session.estimated && !estimateCurrent()
    }
    val choices = remember(index, point, session.course, session.speed, preferred, session.height) {
        if (point == null) emptyList() else index?.windowViews(point, session.course, session.speed, session.height, preferred.takeIf { session.course != null }).orEmpty()
    }
    var page by remember(preferred) { mutableIntStateOf(0) }
    val choice = choices.getOrNull(page) ?: choices.firstOrNull()
    LaunchedEffect(choice) { session.selected = choice }
    LaunchedEffect(point, choice?.hit?.matchedPoint, session.following) {
        if (session.following && point != null) move(point)
    }

    Surface(
        modifier = Modifier.fillMaxWidth().testTag("flight-window-panel"),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // Row 1: Unified cohesive header (Flight mode title + Follow toggle + Close icon).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    TripventoryIcons.Flight,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
                Text(
                    label("flight_mode"),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                if (session.needsFix) {
                    TextButton(
                        onClick = { focusManager.clearFocus(force = true); retry++ },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("flight-window-retry")
                    ) { Text(label("retry")) }
                }
                if (point != null) {
                    val followColor = if (session.following) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                    val followInk = if (session.following) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                    Surface(
                        shape = RoundedCornerShape(999.dp),
                        color = followColor,
                        border = BorderStroke(1.dp, if (session.following) MaterialTheme.colorScheme.primary.copy(alpha = 0.45f) else MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier
                            .heightIn(min = 40.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .clickable { session.following = !session.following }
                            .semantics { selected = session.following }
                            .testTag("flight-window-follow")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(TripventoryIcons.MyLocation, contentDescription = null, modifier = Modifier.size(14.dp), tint = followInk)
                            Text(
                                label(if (session.following) "free_map" else "center"),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = followInk,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                IconButton(
                    onClick = { focusManager.clearFocus(force = true); close() },
                    modifier = Modifier.size(48.dp).testTag("flight-window-close")
                ) {
                    Icon(Icons.Filled.Close, contentDescription = label("close"), modifier = Modifier.size(20.dp))
                }
            }

            // Row 2: Unified segmented side selector (DESIGN_SYSTEM.md §61).
            if (point != null) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(3.dp),
                        horizontalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        listOf(null, WindowSide.LEFT, WindowSide.RIGHT).forEach { side ->
                            val key = side?.name?.lowercase() ?: "both"
                            val enabled = side == null || session.course != null
                            val isSelected = preferred.takeIf { session.course != null } == side
                            val segBg = if (isSelected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh
                            val segInk = when {
                                !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                                isSelected -> MaterialTheme.colorScheme.primary
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 38.dp)
                                    .clip(RoundedCornerShape(999.dp))
                                    .background(segBg)
                                    .clickable(enabled = enabled) { preferred = side }
                                    .semantics { selected = isSelected }
                                    .testTag("flight-window-side-$key")
                                    .padding(horizontal = 8.dp, vertical = 6.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    label(key),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                    color = segInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (session.estimated) {
                Text(
                    label("source_estimated"),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            // Primary landmark card.
            when {
                point == null -> Text(
                    label(if (session.needsFix) "no_fix" else "locating"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                choice == null -> Text(
                    label(if (index == null) "no_catalogue" else "no_sights"),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 4.dp)
                )
                else -> {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { open(choice.place.id) }
                                    .padding(vertical = 4.dp)
                                    .testTag("flight-window-sight"),
                                verticalArrangement = Arrangement.Center
                            ) {
                                val minutes = choice.secondsToClosest?.takeIf { it in 60..600 }?.let { (it / 60.0).roundToInt() }
                                val distText = strings.text(UiTextFlightJourney.UNIT_KM, strings.decimal(choice.hit.distanceMeters / 1000, 0))
                                val etaText = minutes?.let { " · " + strings.text(UiTextFlightJourney.ETA_MINUTES, it.toString()) }.orEmpty()
                                Text(
                                    choice.place.name,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    "${label(choice.side.name.lowercase())} · $distText$etaText",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            if (choices.size > 1) {
                                Surface(
                                    shape = RoundedCornerShape(999.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(999.dp))
                                        .clickable { page = (page + 1) % choices.size }
                                ) {
                                    Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
                                        Text(
                                            "${choices.indexOf(choice) + 1}/${choices.size} ${label("next")}",
                                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                    }
                                }
                            }
                        }
                    }
                    Text(
                        label("visibility"),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            val liveFix = !session.needsFix && !session.estimated
            val projection = handoffProjection
            val visibleRoutes = projection?.visible(cache, Clock.System.now()).orEmpty()
            val visibleChoice = handoffChosen?.takeIf { it in visibleRoutes }
            if (projection != null && visibleRoutes.isNotEmpty()) {
                PlannedHandoff(
                    routes = visibleRoutes,
                    chosen = visibleChoice,
                    onChoose = { route ->
                        if (latestHandoffSource === handoffSource && handoffProjection === projection &&
                            (route == null || projection.canChoose(cache, route, Clock.System.now()))) {
                            handoffChosen = route
                        }
                    },
                    position = point.takeIf { liveFix },
                    course = session.course.takeIf { liveFix },
                    strings = strings,
                    open = { id ->
                        if (latestHandoffSource === handoffSource && handoffProjection === projection &&
                            visibleChoice != null && handoffChosen == visibleChoice &&
                            projection.canOpen(cache, visibleChoice, id, Clock.System.now())) open(id)
                    },
                )
            }

            if (point != null) SolarStrip(point, session.height)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    if (events.isEmpty()) {
        Text(
            strings.text("flight_journey.no_sun"),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.testTag("explore-solar-events")
        )
    } else {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.fillMaxWidth().testTag("explore-solar-events")
        ) {
            events.forEach { event ->
                val hhmm = Instant.fromEpochMilliseconds(event.epochMs).toString().substring(11, 16)
                val timeText = strings.text(UiTextFlightJourney.UTC_SUFFIX, hhmm)
                val bearing = (event.bearing.roundToInt() % 360 + 360) % 360
                val evLabel = strings.text(if (event.rising) "flight_journey.sunrise" else "flight_journey.sunset")
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Icon(
                            TripventoryIcons.DayNight,
                            contentDescription = null,
                            modifier = Modifier.size(13.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            "$evLabel $timeText · $bearing°",
                            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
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
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val strings = LocalUiStrings.current
    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.surface
    val country = session.selected?.place?.countryIso3.orEmpty().mapNotNull { countryNamesByIso3[it] }.joinToString(" · ")
    LaunchedEffect(position) { camera.moveTo(position, 3.0) }
    Surface(
        modifier = modifier.widthIn(max = (146f * fontScale.coerceAtMost(1.45f)).dp).testTag("flight-window-regional-map"),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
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
            if (country.isNotBlank()) Text(
                country,
                style = MaterialTheme.typography.labelMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
internal fun WindowMarker(
    session: WindowSession, camera: MapCameraState, modifier: Modifier
) {
    val point = session.position ?: return
    val accent = MaterialTheme.colorScheme.primary
    val outline = MaterialTheme.colorScheme.surface
    val attraction = MaterialTheme.colorScheme.tertiary
    val ringColor = MaterialTheme.colorScheme.onSurfaceVariant
    val dash = remember { PathEffect.dashPathEffect(floatArrayOf(10f, 8f)) }
    val ringDash = remember { PathEffect.dashPathEffect(floatArrayOf(5f, 7f)) }
    val arrow = remember { Path() }
    Canvas(modifier) {
        val project = camera.projector()
        val here = project(point)
        // Screen-space radar guides (not a distance scale) remain visible over inland flat polygons.
        val radii = listOf(48.dp.toPx(), 108.dp.toPx(), 176.dp.toPx())
        radii.forEachIndexed { idx, r ->
            drawCircle(
                color = ringColor.copy(alpha = if (idx == 0) 0.36f else 0.25f),
                radius = r,
                center = here,
                style = Stroke(width = 1.dp.toPx(), pathEffect = if (idx == 1) ringDash else null)
            )
        }
        val cross = radii.last()
        drawLine(ringColor.copy(alpha = 0.22f), Offset(here.x - cross, here.y), Offset(here.x + cross, here.y), 1.dp.toPx())
        drawLine(ringColor.copy(alpha = 0.18f), Offset(here.x, here.y - cross), Offset(here.x, here.y + cross), 1.dp.toPx())

        session.selected?.let {
            val there = project(it.hit.matchedPoint)
            drawLine(accent.copy(alpha = 0.85f), here, there, 2.2.dp.toPx(), pathEffect = dash)
            drawCircle(attraction.copy(alpha = 0.22f), 14.dp.toPx(), there)
            drawCircle(outline, 8.dp.toPx(), there)
            drawCircle(attraction, 5.5.dp.toPx(), there)
        }
        drawCircle(accent.copy(alpha = 0.20f), 20.dp.toPx(), here)
        val course = session.course
        if (course == null) {
            drawCircle(outline, 10.dp.toPx(), here)
            drawCircle(accent, 7.dp.toPx(), here)
        } else rotate(course.toFloat(), here) {
            val r = 14.dp.toPx()
            arrow.reset()
            arrow.moveTo(here.x, here.y - r)
            arrow.lineTo(here.x + r * 0.72f, here.y + r * 0.8f)
            arrow.lineTo(here.x, here.y + r * 0.48f)
            arrow.lineTo(here.x - r * 0.72f, here.y + r * 0.8f)
            arrow.close()
            drawPath(arrow, outline, style = Stroke(4.dp.toPx()))
            drawPath(arrow, accent)
        }
    }
}
