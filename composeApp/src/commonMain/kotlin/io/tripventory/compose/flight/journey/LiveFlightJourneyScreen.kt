package io.tripventory.compose.flight.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.OsmBasemap
import io.tripventory.compose.explore.map.rememberOsmTileController
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.PositionSource
import io.tripventory.shared.marginalia.DistanceUnit
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * End-to-end Live Flight Journey screen.
 * Mobile-first (360–412 dp map-first layout with compact bottom panel);
 * desktop/tablet (>= 900 dp) recomposes to a full-height map + 360 dp side rail.
 */
@Composable
internal fun LiveFlightJourneyScreen(
    flightId: String,
    api: FlightApi,
    strings: UiStrings,
    onBack: () -> Unit,
    distanceUnit: DistanceUnit = DistanceUnit.KILOMETERS,
    modifier: Modifier = Modifier
) {
    var journey by remember(flightId) { mutableStateOf<FlightJourneyDto?>(null) }
    var loading by remember(flightId) { mutableStateOf(true) }
    var loadError by remember(flightId) { mutableStateOf<io.tripventory.compose.common.UserFacingError?>(null) }
    var reloadNonce by remember(flightId) { mutableIntStateOf(0) }
    var liveRefreshFailed by remember(flightId) { mutableStateOf(false) }
    var ageSinceFetchSeconds by remember(flightId) { mutableStateOf(0L) }

    var cameraMode by remember(flightId) { mutableStateOf(JourneyCameraMode.FIT_ROUTE) }
    var showDayNight by remember(flightId) { mutableStateOf(true) }
    var isReplaying by remember(flightId) { mutableStateOf(false) }
    var replayPlaying by remember(flightId) { mutableStateOf(false) }
    var replayProgress by remember(flightId) { mutableDoubleStateOf(1.0) }
    var replaySpeedIndex by remember(flightId) { mutableIntStateOf(1) } // default 4x
    val replaySpeed = REPLAY_SPEED_OPTIONS[replaySpeedIndex]

    // Honor system reduced-motion setting.
    var reducedMotion by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        val scale = coroutineContext[MotionDurationScale] ?: return@LaunchedEffect
        snapshotFlow { scale.scaleFactor }.collect { reducedMotion = it == 0f }
    }

    // Load & adaptively poll journey payload; guard stale responses by flightId.
    LaunchedEffect(flightId, api, reloadNonce) {
        if (journey == null) loading = true
        loadError = null
        var retryMs = 2_000L
        while (true) {
            try {
                val fetched = api.flightJourney(flightId)
                currentCoroutineContext().ensureActive()
                retryMs = 2_000L
                ageSinceFetchSeconds = 0L
                liveRefreshFailed = false
                journey = fetched
                loading = false
                loadError = null
                val nextPollSec = fetched?.pollAfterSeconds ?: break
                delay(nextPollSec.coerceIn(30, 900) * 1000L)
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                loading = false
                if (journey == null) {
                    loadError = io.tripventory.compose.common.userFacingError(error, strings.text(UiTextFlightJourney.ERROR_LOAD))
                    break
                }
                liveRefreshFailed = true
                delay(retryMs)
                retryMs = (retryMs * 2).coerceAtMost(60_000L)
            }
        }
    }

    LaunchedEffect(journey) {
        val snapshot = journey ?: return@LaunchedEffect
        if (snapshot.currentPosition?.freshnessSeconds == null &&
            snapshot.positionSource != PositionSource.ESTIMATED.name
        ) return@LaunchedEffect
        val received = TimeSource.Monotonic.markNow()
        while (true) {
            ageSinceFetchSeconds = received.elapsedNow().inWholeSeconds
            delay(1000L)
        }
    }

    // Smooth replay playback loop using real frame delta timestamps.
    LaunchedEffect(replayPlaying, replaySpeed, reducedMotion) {
        if (!replayPlaying) return@LaunchedEffect
        if (replayProgress >= 1.0) replayProgress = 0.0
        var lastNanos = withFrameNanos { it }
        while (replayPlaying && replayProgress < 1.0) {
            if (reducedMotion) {
                delay(250L)
                replayProgress = advanceReplayProgress(replayProgress, 250L, replaySpeed)
            } else {
                val nowNanos = withFrameNanos { it }
                val elapsedMs = ((nowNanos - lastNanos) / 1_000_000L).coerceIn(0L, 100L)
                lastNanos = nowNanos
                replayProgress = advanceReplayProgress(replayProgress, elapsedMs, replaySpeed)
            }
            if (replayProgress >= 1.0) {
                replayPlaying = false
            }
        }
    }

    val currentJourney = remember(journey, ageSinceFetchSeconds) {
        journey?.advanceEstimate(ageSinceFetchSeconds)
    }
    if (loading && currentJourney == null) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("flight-journey-back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(strings.text(UiTextFlightJourney.BACK), modifier = Modifier.padding(start = 8.dp))
                }
                LoadingState()
            }
        }
        return
    }
    if (loadError != null && currentJourney == null) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("flight-journey-back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(strings.text(UiTextFlightJourney.BACK), modifier = Modifier.padding(start = 8.dp))
                }
                RetryState(
                    error = loadError ?: io.tripventory.compose.common.UserFacingError(strings.text(UiTextFlightJourney.ERROR_LOAD)),
                    onRetry = { reloadNonce++ }
                )
            }
        }
        return
    }
    if (currentJourney == null) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.testTag("flight-journey-back")) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(strings.text(UiTextFlightJourney.BACK), modifier = Modifier.padding(start = 8.dp))
                }
                Text(strings.text(UiTextFlightJourney.NOT_FOUND), modifier = Modifier.testTag("flight-journey-not-found"))
            }
        }
        return
    }

    val freshnessSeconds = currentJourney.currentPosition?.freshnessSeconds?.plus(ageSinceFetchSeconds)
    val source = presentedPositionSource(parsePositionSource(currentJourney.positionSource), freshnessSeconds, liveRefreshFailed)
    val phase = parseJourneyPhase(currentJourney.phase)
    val isSynthetic = currentJourney.isSynthetic || currentJourney.providerCode == "DEMO_SYNTHETIC"
    val sourcePresentation = presentPositionSource(
        source = source,
        primary = MaterialTheme.colorScheme.primary,
        surfaceVariant = MaterialTheme.colorScheme.surfaceVariant,
        onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant,
        isSynthetic = isSynthetic
    )
    val originCoord = remember(currentJourney.origin) {
        currentJourney.origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    }
    val destCoord = remember(currentJourney.destination, currentJourney.actualDestination) {
        effectiveDestination(currentJourney)?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    }
    val fallbackGreatCircle = remember(originCoord, destCoord) {
        if (originCoord != null && destCoord != null) {
            FlightRouteGeometry.greatCircle(originCoord, destCoord, maxStepDegrees = 2.0)
        } else emptyList()
    }
    val recordedTrackCoords = remember(currentJourney.flownTrack) {
        currentJourney.flownTrack.mapNotNull { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    }
    val replayFrame = remember(isReplaying, replayProgress, currentJourney.flownTrack, fallbackGreatCircle) {
        if (isReplaying) {
            FlightJourneyEngine.replayFrameAt(currentJourney.flownTrack, fallbackGreatCircle, replayProgress)
        } else null
    }

    // Active coordinates & telemetry switch seamlessly between live/static state and replay frame.
    val aircraftPosition = replayFrame?.position ?: currentJourney.currentPosition?.let {
        GeoCoordinate.fromNullable(it.latitude, it.longitude)
    }
    val aircraftHeading = if (isReplaying) replayFrame?.headingDegrees else currentJourney.currentPosition?.headingDegrees
    val showTelemetryPill = isReplaying ||
        (phase != io.tripventory.shared.flight.journey.FlightJourneyPhase.LANDED &&
            (source == PositionSource.LIVE_OBSERVED || (isSynthetic && !liveRefreshFailed)))
    val displayedSpeed = if (isReplaying) replayFrame?.groundSpeedKmh
        else currentJourney.currentPosition?.groundSpeedKmh?.takeIf { showTelemetryPill }
    val displayedAlt = if (isReplaying) replayFrame?.altitudeMeters
        else currentJourney.currentPosition?.altitudeMeters?.takeIf { showTelemetryPill }
    val displayedProgress = replayFrame?.progressFraction ?: currentJourney.progress.progressFraction
    val displayedTraveledKm = replayFrame?.distanceTraveledKm ?: currentJourney.progress.distanceTraveledKm
    val displayedRemainingKm = replayFrame?.distanceRemainingKm ?: currentJourney.progress.distanceRemainingKm

    val flownPoints = remember(recordedTrackCoords, fallbackGreatCircle, displayedProgress, isReplaying, replayFrame, source) {
        when {
            source == PositionSource.UNAVAILABLE -> emptyList()
            recordedTrackCoords.size >= 2 -> {
                if (isReplaying) {
                    val segIdx = replayFrame?.segmentIndex?.takeIf { it >= 0 }
                        ?: ((recordedTrackCoords.lastIndex) * replayProgress).toInt()
                    val endIdx = segIdx.coerceIn(0, recordedTrackCoords.lastIndex)
                    recordedTrackCoords.subList(0, endIdx + 1) + listOfNotNull(replayFrame?.position)
                } else {
                    recordedTrackCoords
                }
            }
            fallbackGreatCircle.size >= 2 && displayedProgress != null && displayedProgress > 0.0 -> {
                val endIdx = ((fallbackGreatCircle.lastIndex) * displayedProgress).toInt().coerceIn(0, fallbackGreatCircle.lastIndex)
                fallbackGreatCircle.subList(0, endIdx + 1) + listOfNotNull(aircraftPosition)
            }
            else -> emptyList()
        }
    }

    val utcEpochMs = remember(currentJourney.evaluatedAtUtc) {
        runCatching { Instant.parse(currentJourney.evaluatedAtUtc).toEpochMilliseconds() }
            .getOrElse { Clock.System.now().toEpochMilliseconds() }
    }
    val camera = remember(flightId) { MapCameraState(zoom = 2.5, preventRepeatedWorld = false) }
    val osmController = rememberOsmTileController()
    val mapDescription = strings.text(
        UiTextFlightJourney.MAP_DESCRIPTION,
        currentJourney.origin?.iataCode ?: "—",
        effectiveDestination(currentJourney)?.iataCode ?: "—"
    )

    val onToggleReplayPlay = {
        if (!isReplaying) {
            isReplaying = true
            replayProgress = 0.0
            replayPlaying = true
        } else {
            replayPlaying = !replayPlaying
        }
    }
    val onSeekReplay: (Double) -> Unit = { value ->
        isReplaying = true
        replayPlaying = false
        replayProgress = value.coerceIn(0.0, 1.0)
    }
    val onCycleReplaySpeed = {
        replaySpeedIndex = (replaySpeedIndex + 1) % REPLAY_SPEED_OPTIONS.size
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("flight-journey-screen")
    ) {
        val wideLayout = maxWidth >= 900.dp
        if (wideLayout) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    LiveFlightMapCanvas(
                        origin = currentJourney.origin,
                        destination = currentJourney.destination,
                        actualDestination = currentJourney.actualDestination,
                        aircraftPosition = aircraftPosition,
                        aircraftHeading = aircraftHeading,
                        flownPoints = flownPoints,
                        positionSource = source,
                        camera = camera,
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        utcEpochMs = utcEpochMs,
                        reducedMotion = reducedMotion,
                        description = mapDescription,
                        onUserGesture = { cameraMode = cameraModeAfterUserGesture(cameraMode) },
                        osmOverlay = osmController?.let { ctrl -> { cam, mod -> OsmBasemap(cam, ctrl, mod) } },
                        isSynthetic = isSynthetic
                    )
                    FlightJourneyTopBar(
                        journey = currentJourney,
                        sourcePresentation = sourcePresentation,
                        phase = phase,
                        strings = strings,
                        onBack = onBack,
                        modifier = Modifier.align(Alignment.TopCenter).padding(16.dp)
                    )
                    FlightMapControls(
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        hasAircraft = aircraftPosition != null,
                        strings = strings,
                        onFollowAircraft = { cameraMode = JourneyCameraMode.FOLLOW_AIRCRAFT },
                        onFitRoute = { cameraMode = JourneyCameraMode.FIT_ROUTE },
                        onToggleDayNight = { showDayNight = !showDayNight },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    )
                    FlightTelemetryPill(
                        speedKmh = displayedSpeed,
                        altitudeMeters = displayedAlt,
                        unit = distanceUnit,
                        strings = strings,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
                    )
                }
                Column(
                    modifier = Modifier
                        .width(360.dp)
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.background)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    FlightJourneyPanel(
                        journey = currentJourney,
                        sourcePresentation = sourcePresentation,
                        phase = phase,
                        displayedProgressFraction = displayedProgress,
                        displayedTraveledKm = displayedTraveledKm,
                        displayedRemainingKm = displayedRemainingKm,
                        freshnessSeconds = freshnessSeconds,
                        isReplaying = isReplaying,
                        replayProgress = replayProgress,
                        replayPlaying = replayPlaying,
                        replaySpeed = replaySpeed,
                        unit = distanceUnit,
                        strings = strings,
                        onToggleReplayPlay = onToggleReplayPlay,
                        onSeekReplay = onSeekReplay,
                        onCycleReplaySpeed = onCycleReplaySpeed,
                        compact = false
                    )
                }
            }
        } else {
            // Mobile-first layout: immersive map fills upper ~70%, compact sheet docked cleanly below.
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    LiveFlightMapCanvas(
                        origin = currentJourney.origin,
                        destination = currentJourney.destination,
                        actualDestination = currentJourney.actualDestination,
                        aircraftPosition = aircraftPosition,
                        aircraftHeading = aircraftHeading,
                        flownPoints = flownPoints,
                        positionSource = source,
                        camera = camera,
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        utcEpochMs = utcEpochMs,
                        reducedMotion = reducedMotion,
                        description = mapDescription,
                        onUserGesture = { cameraMode = cameraModeAfterUserGesture(cameraMode) },
                        osmOverlay = osmController?.let { ctrl -> { cam, mod -> OsmBasemap(cam, ctrl, mod) } },
                        isSynthetic = isSynthetic
                    )
                    FlightJourneyTopBar(
                        journey = currentJourney,
                        sourcePresentation = sourcePresentation,
                        phase = phase,
                        strings = strings,
                        onBack = onBack,
                        modifier = Modifier.align(Alignment.TopCenter).padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                    FlightMapControls(
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        hasAircraft = aircraftPosition != null,
                        strings = strings,
                        onFollowAircraft = { cameraMode = JourneyCameraMode.FOLLOW_AIRCRAFT },
                        onFitRoute = { cameraMode = JourneyCameraMode.FIT_ROUTE },
                        onToggleDayNight = { showDayNight = !showDayNight },
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 12.dp)
                    )
                    FlightTelemetryPill(
                        speedKmh = displayedSpeed,
                        altitudeMeters = displayedAlt,
                        unit = distanceUnit,
                        strings = strings,
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 12.dp)
                    )
                }
                FlightJourneyPanel(
                    journey = currentJourney,
                    sourcePresentation = sourcePresentation,
                    phase = phase,
                    displayedProgressFraction = displayedProgress,
                    displayedTraveledKm = displayedTraveledKm,
                    displayedRemainingKm = displayedRemainingKm,
                    freshnessSeconds = freshnessSeconds,
                    isReplaying = isReplaying,
                    replayProgress = replayProgress,
                    replayPlaying = replayPlaying,
                    replaySpeed = replaySpeed,
                    unit = distanceUnit,
                    strings = strings,
                    onToggleReplayPlay = onToggleReplayPlay,
                    onSeekReplay = onSeekReplay,
                    onCycleReplaySpeed = onCycleReplaySpeed,
                    compact = true
                )
            }
        }
        if (liveRefreshFailed) {
            androidx.compose.material3.Button(
                onClick = { reloadNonce++ },
                modifier = Modifier.align(Alignment.CenterStart).padding(12.dp).testTag("flight-journey-retry")
            ) { Text(strings.text(UiTextFlightJourney.RETRY)) }
        }
    }
}

internal fun FlightJourneyDto.advanceEstimate(elapsedSeconds: Long): FlightJourneyDto {
    if (elapsedSeconds <= 0 || isSynthetic || positionSource != PositionSource.ESTIMATED.name) return this
    val start = origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return this
    val end = effectiveDestination(this)?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return this
    fun millis(value: String?) = value?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
    val dep = millis(actualDepartureUtc ?: revisedDepartureUtc ?: scheduledDepartureUtc) ?: return this
    val arr = millis(revisedArrivalUtc ?: scheduledArrivalUtc) ?: return this
    val now = (millis(evaluatedAtUtc) ?: return this) + elapsedSeconds * 1000L
    if (arr <= dep || now < dep) return this
    val estimate = FlightJourneyEngine.estimateFromSchedule(start, end, dep, arr, now)
    return copy(
        phase = if (now >= arr) "UNKNOWN" else estimate.phase.name,
        currentPosition = currentPosition?.copy(
            latitude = estimate.position.latitude, longitude = estimate.position.longitude,
            headingDegrees = estimate.headingDegrees
        ),
        progress = progress.copy(
            progressFraction = estimate.progressFraction, distanceTraveledKm = estimate.distanceTraveledKm,
            distanceRemainingKm = estimate.distanceRemainingKm, totalDistanceKm = estimate.totalDistanceKm
        )
    )
}

/** Minimal entry action button embedded inside FlightDetailPage. */
@Composable
internal fun FlightJourneyEntryButton(
    flightId: String,
    strings: UiStrings,
    onOpenJourney: ((String) -> Unit)?,
    modifier: Modifier = Modifier
) {
    if (onOpenJourney == null) return
    Button(
        onClick = { onOpenJourney(flightId) },
        modifier = modifier.fillMaxWidth().testTag("flight-detail-open-journey")
    ) {
        Icon(io.tripventory.compose.TripventoryIcons.Route, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(strings.text(UiTextFlightJourney.OPEN_ACTION))
    }
}
