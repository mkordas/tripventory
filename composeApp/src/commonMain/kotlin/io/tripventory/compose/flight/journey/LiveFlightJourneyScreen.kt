package io.tripventory.compose.flight.journey

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AirportChipDialog
import io.tripventory.compose.FlightApi
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.briefingHistoryWasDenied
import io.tripventory.compose.privateHistoryFrame
import io.tripventory.compose.privateFlightProjectionKeys
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.isRetryableForOfflineRead
import io.tripventory.compose.common.LoadingState
import io.tripventory.compose.common.RetryState
import io.tripventory.compose.common.rememberReducedMotion
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.compose.explore.map.OsmBasemap
import io.tripventory.compose.explore.map.rememberOsmTileController
import io.tripventory.compose.platformPrefersReducedMotion
import io.tripventory.compose.motion.LocalMotionForegroundState
import io.tripventory.compose.motion.rememberMotionAppLifecycle
import io.tripventory.compose.globe.GlobeCameraState
import io.tripventory.compose.globe.GlobeShaders
import io.tripventory.compose.globe.GlobeLook
import io.tripventory.compose.globe.GlobeStyle
import io.tripventory.compose.globe.LocalGlobeLook
import io.tripventory.compose.globe.rememberGlobeFlags
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.FlightJourneyDto
import io.tripventory.shared.api.FlightJourneyPositionDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FlightRouteGeometry
import io.tripventory.shared.flight.journey.FlightJourneyEngine
import io.tripventory.shared.flight.journey.FlightJourneyPhase
import io.tripventory.shared.flight.journey.PositionSource
import io.tripventory.shared.marginalia.DistanceUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.time.Instant
import kotlin.time.TimeSource

/**
 * End-to-end Live Flight Journey screen.
 * Mobile-first (360–412 dp map-first layout with compact expandable sheet);
 * tablet portrait (600–839 dp) centers a floating sheet;
 * desktop/tablet landscape (>= 840 dp) recomposes to a full-height map + side rail.
 */
@Composable
internal fun LiveFlightJourneyScreen(
    flightId: String,
    api: FlightApi,
    readCache: io.tripventory.shared.offline.OfflineReadCache,
    placeCatalogue: io.tripventory.shared.offline.places.PlaceOfflineCatalogue,
    strings: UiStrings,
    onBack: () -> Unit,
    airportsByIata: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    distanceUnit: DistanceUnit = DistanceUnit.KILOMETERS,
    modifier: Modifier = Modifier,
    briefingBlockedByPendingCorrection: Boolean,
    briefingPendingCorrection: Boolean,
    canReadBriefing: () -> Boolean,
    savedFlight: io.tripventory.shared.domain.SavedFlightOption? = null,
) {
    val historyScopes = privateFlightProjectionKeys + io.tripventory.shared.offline.OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE
    val readScopes = journeyPrivateScopes(flightId)
    val historyFrame = privateHistoryFrame(readCache, historyScopes)
    val routeFrame = privateHistoryFrame(readCache, readScopes)
    val disconnected by OfflineMode.disconnected.collectAsState()
    val packAccess by readCache.flightPackAccess.collectAsState()
    val initialPreparedRead = remember(flightId, readCache) { InitialPreparedJourneyRead(readCache, flightId) }
    var journey by remember(flightId, readCache) { mutableStateOf<FlightJourneyDto?>(null) }
    var journeyStamp by remember(flightId, readCache) { mutableStateOf(readCache.privateReadRevocations.value) }
    var fromPreparedPack by remember(flightId, readCache) { mutableStateOf(false) }
    var preparedGeneration by remember(flightId, readCache) { mutableStateOf(packAccess.generation) }
    val activeCache by rememberUpdatedState(readCache)
    val activeId by rememberUpdatedState(flightId)
    val activeCanRead by rememberUpdatedState(canReadBriefing)
    val activeBlocked by rememberUpdatedState(briefingBlockedByPendingCorrection)
    fun historyCurrent() = activeCache === readCache && activeId == flightId && !activeBlocked && activeCanRead() &&
        !briefingHistoryWasDenied(readCache) && historyScopes.none(readCache::privateReadDenied)
    fun routeAuthorizationCurrent(): Boolean = historyCurrent() && readScopes.all {
        !readCache.privateReadDenied(it) && journeyStamp.currentFor(readCache.privateReadRevocations.value, it)
    }
    fun currentJourneyAllowed(): Boolean = journeyActionCanStart(readCache, fromPreparedPack, preparedGeneration, routeAuthorizationCurrent())
    var offlineNotice by remember(flightId, readCache) { mutableStateOf<JourneyOfflineNotice?>(null) }
    var airportCardIata by remember(flightId, readCache) { mutableStateOf<String?>(null) }
    var loading by remember(flightId, readCache) { mutableStateOf(true) }
    var loadError by remember(flightId, readCache) { mutableStateOf<io.tripventory.compose.common.UserFacingError?>(null) }
    var reloadNonce by remember(flightId, readCache) { mutableIntStateOf(0) }
    var liveRefreshFailed by remember(flightId, readCache) { mutableStateOf(false) }
    var ageSinceFetchSeconds by remember(flightId, readCache) { mutableStateOf(0L) }

    var cameraMode by remember(flightId, readCache) { mutableStateOf(JourneyCameraMode.FIT_ROUTE) }
    var view by remember(flightId, readCache) { mutableStateOf(JourneyView.MAP) }
    val globeCamera = remember(flightId, readCache) { GlobeCameraState() }
    val look = LocalGlobeLook.current ?: remember { GlobeLook() }
    // Offline the pictures may be missing here, but the choice stays for the next globe.
    var pictureless by remember(flightId, readCache) { mutableStateOf(false) }
    val globeStyle = look.style?.takeUnless { pictureless } ?: GlobeStyle.ATLAS
    var topChromeHeight by remember(flightId, readCache) { mutableStateOf(116.dp) }
    val density = LocalDensity.current
    var showDayNight by remember(flightId, readCache) { mutableStateOf(true) }
    var isReplaying by remember(flightId, readCache) { mutableStateOf(false) }
    var replayPlaying by remember(flightId, readCache) { mutableStateOf(false) }
    var replayGeneration by remember(flightId, readCache) { mutableStateOf(0L) }
    var replayProgress by remember(flightId, readCache) { mutableDoubleStateOf(1.0) }
    var replaySpeedIndex by remember(flightId, readCache) { mutableIntStateOf(1) } // default 4x
    val replaySpeed = REPLAY_SPEED_OPTIONS[replaySpeedIndex]
    val foreground = rememberMotionAppLifecycle()
    val reducedMotion = rememberReducedMotion() || platformPrefersReducedMotion()

    fun startReplayPlayback() {
        val state = foreground.current
        if (!state.inForeground) return
        replayGeneration = state.pauseGeneration
        replayPlaying = true
    }

    // One current, exact-flight route read. History denial and own-journey denial hide
    // archived bytes without deleting the user's saved flight track.
    LaunchedEffect(flightId, readCache, api, reloadNonce, historyFrame.key, historyFrame.denied, disconnected,
        briefingBlockedByPendingCorrection, briefingPendingCorrection) {
        val scope = io.tripventory.shared.offline.OfflineReadCache.flightJourneyReadScope(flightId)
        // Do not lose a durable route while the controller is still hydrating account authorization.
        // Only the first eligible read can restore it, before the network attempt; subsequent
        // revocations/regrants still require the existing authoritative exact-flight response.
        initialPreparedRead.take(::historyCurrent, briefingPendingCorrection)?.let { prepared ->
            journeyStamp = prepared.stamp
            preparedGeneration = prepared.generation
            fromPreparedPack = true
            journey = prepared.journey
        }
        if (!historyCurrent() || disconnected) {
            loading = false
            if (!currentJourneyAllowed()) { journey = null; replayPlaying = false; isReplaying = false }
            return@LaunchedEffect
        }
        if (journey == null) loading = true
        loadError = null
        var retryMs = 2_000L
        while (true) {
            if (!historyCurrent() || OfflineMode.disconnected.value) break
            val stamp = readCache.privateReadRevocations.value
            val attempt = readCache.beginPrivateRead(scope)
            fun current() = historyCurrent() && readCache.currentPrivateRead(scope, attempt) &&
                readScopes.all { stamp.currentFor(readCache.privateReadRevocations.value, it) }
            try {
                val fetched = api.flightJourney(flightId)
                currentCoroutineContext().ensureActive()
                if (!current()) return@LaunchedEffect
                if (fetched == null || fetched.flightId != flightId) {
                    // Runtime Ktor converts authoritative 404 to null. Keep archive bytes, but
                    // persist the exact route refusal; a wrong-ID payload is not authorization.
                    if (fetched == null) readCache.authorizeJourneyResponse(flightId, attempt, null, ::historyCurrent)
                    journey = null
                    loading = false
                    break
                }
                if (!readCache.authorizeJourneyResponse(flightId, attempt, fetched, ::historyCurrent) || !current()) {
                    journey = null
                    loading = false
                    break
                }
                currentCoroutineContext().ensureActive()
                if (!current()) return@LaunchedEffect
                retryMs = 2_000L
                ageSinceFetchSeconds = 0L
                liveRefreshFailed = false
                journeyStamp = stamp
                fromPreparedPack = false
                journey = fetched
                loading = false
                loadError = null
                val nextPollSec = fetched.pollAfterSeconds ?: break
                delay(nextPollSec.coerceIn(30, 900) * 1000L)
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                currentCoroutineContext().ensureActive()
                if (!current()) return@LaunchedEffect
                loading = false
                if (isAuthoritativeDenial(error)) {
                    journey = null
                    replayPlaying = false
                    isReplaying = false
                    liveRefreshFailed = false
                    readCache.recordJourneyDenial(flightId, attempt, error)
                } else if (!isRetryableForOfflineRead(error) && !isRejectedJourneyTransport(error) &&
                    !OfflineMode.disconnected.value) {
                    journey = null
                    liveRefreshFailed = false
                }
                if (journey == null || !currentJourneyAllowed()) {
                    loadError = io.tripventory.compose.common.userFacingError(error, strings.text(UiTextFlightJourney.ERROR_LOAD))
                    break
                }
                liveRefreshFailed = true
                if (journey?.archiveState == "SAVED" || OfflineMode.disconnected.value) break
                delay(retryMs)
                retryMs = (retryMs * 2).coerceAtMost(60_000L)
            }
        }
    }

    // A successful local collection replacement may advance a prepared estimate's generation.
    // Adopt only the newly confirmed pack, never re-stamp the old remembered route.
    LaunchedEffect(packAccess, routeFrame.key) {
        if (fromPreparedPack && packAccess.allowed && preparedGeneration != packAccess.generation && routeAuthorizationCurrent()) {
            val replacement = readCache.preparedJourney(flightId)
            preparedGeneration = packAccess.generation
            journey = replacement?.restoreEstimate()
        }
    }

    // Tick every 15s (not 1s) to eliminate unnecessary full-screen Canvas recomposition churn.
    LaunchedEffect(journey) {
        ageSinceFetchSeconds = 0L
        val snapshot = journey ?: return@LaunchedEffect
        if (snapshot.currentPosition?.freshnessSeconds == null &&
            snapshot.positionSource != PositionSource.ESTIMATED.name
        ) return@LaunchedEffect
        val received = TimeSource.Monotonic.markNow()
        while (true) {
            delay(15_000L)
            ageSinceFetchSeconds = received.elapsedNow().inWholeSeconds
        }
    }

    // Keep an explicit replay paused after backgrounding, including a pause/resume between frames.
    LaunchedEffect(flightId, readCache, replayPlaying, replayGeneration, replaySpeed, reducedMotion, foreground) {
        if (!replayPlaying) return@LaunchedEffect
        val generation = replayGeneration
        runJourneyReplayClock(
            foreground = foreground, generation = generation,
            reducedMotion = reducedMotion || platformPrefersReducedMotion(), speed = replaySpeed,
            playing = { replayPlaying && replayGeneration == generation }, progress = { replayProgress },
            onProgress = { if (replayGeneration == generation) replayProgress = it },
            onPause = { if (replayGeneration == generation) replayPlaying = false },
        )
    }
    LaunchedEffect(reducedMotion, cameraMode) {
        if (reducedMotion && cameraMode == JourneyCameraMode.CINEMATIC) {
            replayPlaying = false
            cameraMode = JourneyCameraMode.FIT_ROUTE
        }
    }

    val visibleJourney = journey?.takeIf { !routeFrame.denied && currentJourneyAllowed() }?.let {
        if (fromPreparedPack) it.withSavedActualTimes(savedFlight) else it
    }
    val currentJourney = remember(visibleJourney, ageSinceFetchSeconds) { visibleJourney?.advanceEstimate(ageSinceFetchSeconds) }
    if (loading && currentJourney == null) {
        Box(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(20.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp).testTag("flight-journey-back")) {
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
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp).testTag("flight-journey-back")) {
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
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp).testTag("flight-journey-back")) {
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
    // Filter valid track entries FIRST so gapIndices always align 1:1 with recordedTrackCoords.
    val validTrackPoints = remember(currentJourney.flownTrack) {
        currentJourney.flownTrack.filter { GeoCoordinate.fromNullable(it.latitude, it.longitude) != null }
    }
    val recordedTrackCoords = remember(validTrackPoints) {
        validTrackPoints.mapNotNull { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
    }
    val routeBounds = remember(fallbackGreatCircle, recordedTrackCoords, currentJourney.destination) {
        val planned = currentJourney.destination?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) }
        journeyBounds(fallbackGreatCircle + listOfNotNull(planned), recordedTrackCoords)
    }
    val gaps = remember(validTrackPoints, currentJourney.archiveState) {
        if (currentJourney.archiveState in setOf("SAVED", "SESSION")) FlightJourneyEngine.gapIndices(validTrackPoints) else emptySet()
    }
    val replay = remember(validTrackPoints, fallbackGreatCircle, gaps) {
        FlightJourneyEngine.prepareReplay(validTrackPoints, fallbackGreatCircle, gaps)
    }
    val replayFrame = if (isReplaying) replay(replayProgress) else null

    val inGap = replayFrame?.inGap == true
    val aircraftPosition = if (isReplaying) replayFrame?.position?.takeUnless { inGap } else currentJourney.currentPosition?.let {
        GeoCoordinate.fromNullable(it.latitude, it.longitude)
    }
    val aircraftHeading = if (isReplaying) replayFrame?.headingDegrees else currentJourney.currentPosition?.headingDegrees
    val showTelemetryPill = isReplaying ||
        (phase != FlightJourneyPhase.LANDED &&
            (source == PositionSource.LIVE_OBSERVED || (isSynthetic && !liveRefreshFailed)))
    val displayedSpeed = if (inGap) null else if (isReplaying) replayFrame?.groundSpeedKmh
        else currentJourney.currentPosition?.groundSpeedKmh?.takeIf { showTelemetryPill }
    val displayedAlt = if (inGap) null else if (isReplaying) replayFrame?.altitudeMeters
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
                    recordedTrackCoords.subList(0, endIdx + 1) + listOfNotNull(aircraftPosition)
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

    val flownSegments = remember(flownPoints, gaps) {
        val cuts = listOf(0) + gaps.filter { it < flownPoints.size }.sorted() + flownPoints.size
        cuts.zipWithNext { start, end -> flownPoints.subList(start, end) }
    }
    val globeInstant = remember(currentJourney, replayFrame, isReplaying, ageSinceFetchSeconds / 60) {
        journeyGlobeInstant(currentJourney, replayFrame?.recordedAtUtc, replayProgress.takeIf { isReplaying }, ageSinceFetchSeconds)
    }
    val onAirportClick: ((String) -> Unit)? = if (airportsByIata.isNotEmpty()) {
        { code -> if (airportsByIata.containsKey(code.uppercase())) airportCardIata = code.uppercase() }
    } else null

    val offlineActions: @Composable () -> Unit = {
        key(readCache, flightId) {
            JourneyOfflineActions(
                flight = currentJourney,
                cache = readCache,
                strings = strings,
                scope = rememberCoroutineScope(),
                preparePlaces = {
                    io.tripventory.compose.cancellableRunCatching {
                        placeCatalogue.ensureAvailable()
                        placeCatalogue.exploreCatalogue(strings.language.code) != null
                    }.getOrDefault(false)
                },
                download = { api.downloadFlightTrack(flightId) },
                identify = { api.identifyFlightAircraft(flightId) },
                onNotice = { if (routeAuthorizationCurrent()) offlineNotice = it },
                onDenied = { journey = null; loading = false; replayPlaying = false; isReplaying = false; offlineNotice = null },
                currentFlight = { journey?.takeIf { routeAuthorizationCurrent() } },
                canStart = ::currentJourneyAllowed,
                onSaved = {
                    if (routeAuthorizationCurrent()) {
                        fromPreparedPack = readCache.preparedJourney(flightId) == it
                        preparedGeneration = readCache.flightPackAccess.value.generation
                        isReplaying = false
                        replayPlaying = false
                        journey = it
                    }
                }
            )
        }
    }
    val camera = remember(flightId, readCache) { MapCameraState(zoom = 2.5, preventRepeatedWorld = false) }
    val osmController = rememberOsmTileController()
    val mapDescription = strings.text(
        UiTextFlightJourney.MAP_DESCRIPTION,
        currentJourney.origin?.iataCode ?: "—",
        effectiveDestination(currentJourney)?.iataCode ?: "—"
    )

    val onToggleReplayPlay = {
        if (foreground.current.inForeground) {
            if (!isReplaying) {
                isReplaying = true
                replayProgress = 0.0
                startReplayPlayback()
            } else if (replayPlaying) {
                replayPlaying = false
            } else {
                startReplayPlayback()
            }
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

    val globePath = remember(recordedTrackCoords, fallbackGreatCircle, gaps, source, isSynthetic, isReplaying, replayFrame, displayedProgress, currentJourney.status) {
        journeyDisplayedPath(recordedTrackCoords, fallbackGreatCircle, gaps, source, isSynthetic, isReplaying,
            replayFrame, displayedProgress, cancelled = currentJourney.status == "CANCELLED")
    }
    val airports = listOfNotNull(currentJourney.origin, currentJourney.destination, currentJourney.actualDestination).map { it.iataCode }.distinct()
    val countryOf = airports.mapNotNull { code -> airportsByIata[code]?.countryName?.let { code to it } }.toMap()
    val countryFlags = rememberGlobeFlags(countryOf.values.toSet())
    val flags = remember(countryOf, countryFlags) { countryOf.mapNotNull { (code, country) -> countryFlags[country]?.let { code to it } }.toMap() }
    val globe: @Composable () -> Unit = {
        CompositionLocalProvider(LocalMotionForegroundState provides foreground) {
            FlightJourneyGlobe(
                input = remember(currentJourney, source, aircraftPosition, aircraftHeading, globePath, inGap, showDayNight, globeInstant, isReplaying) {
                    JourneyGlobeInput(currentJourney, source, isSynthetic, aircraftPosition, aircraftHeading, globePath.segments, inGap,
                        sunEpochMs = globeInstant.takeIf { showDayNight }, flownSource = globePath.source, replaying = isReplaying)
                },
                route = fallbackGreatCircle,
                track = recordedTrackCoords,
                camera = globeCamera,
                style = globeStyle,
                onStyleUnavailable = { pictureless = true },
                flags = if (look.flags) flags else emptyMap(),
                cameraMode = cameraMode,
                onCameraMode = { cameraMode = it },
                replayProgress = replayProgress.takeIf { isReplaying },
                reducedMotion = reducedMotion,
                description = mapDescription,
                strings = strings,
                insets = PaddingValues(start = 12.dp, top = topChromeHeight + 8.dp, end = 12.dp, bottom = 68.dp),
                telemetry = {
                    FlightTelemetryPill(
                        speedKmh = displayedSpeed,
                        altitudeMeters = displayedAlt,
                        unit = distanceUnit,
                        strings = strings,
                        compact = true,
                    )
                },
            )
        }
    }
    val viewOptions: @Composable (Modifier) -> Unit = { place ->
        JourneyViewOptions(
            view = view,
            onView = {
                view = it
                if (it == JourneyView.MAP) cameraMode = cameraMode.onFlatMap()
            },
            style = globeStyle.takeIf { GlobeShaders.isSupported },
            onStyle = { pictureless = false; look.style = it },
            flags = look.flags,
            onFlags = if (flags.isEmpty()) null else ({ look.flags = !look.flags }),
            dayNightAvailable = globeInstant != null,
            showDayNight = showDayNight,
            onToggleDayNight = { showDayNight = !showDayNight },
            filming = cameraMode == JourneyCameraMode.CINEMATIC,
            // A film is continuous movement, so it is not offered when the system asks for less of it.
            onPlayFilm = if (reducedMotion || fallbackGreatCircle.size < 2) null else ({
                if (foreground.current.inForeground && !platformPrefersReducedMotion()) {
                    cameraMode = JourneyCameraMode.CINEMATIC
                    isReplaying = true
                    replayProgress = 0.0
                    startReplayPlayback()
                }
            }),
            strings = strings,
            modifier = place
        )
    }

    @Composable
    fun TopChromeOverlay(padH: Int, padV: Int) {
        Column(
            modifier = Modifier.fillMaxWidth()
                .onSizeChanged { topChromeHeight = with(density) { it.height.toDp() } }
                .padding(horizontal = padH.dp, vertical = padV.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            FlightJourneyTopBar(
                journey = currentJourney,
                sourcePresentation = sourcePresentation,
                phase = phase,
                isReplaying = isReplaying,
                strings = strings,
                onBack = onBack,
                offlineActions = offlineActions,
                modifier = Modifier.fillMaxWidth(),
                replayTime = replayFrame?.recordedAtUtc?.let { formatJourneyClockTime(it, strings = strings) }
            )
            viewOptions(Modifier.fillMaxWidth())
            offlineNotice?.let { notice ->
                JourneyOfflineNoticeCard(
                    notice = notice,
                    strings = strings,
                    onClose = { offlineNotice = null },
                    modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth()
                )
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).testTag("flight-journey-screen")
    ) {
        val wideLayout = maxWidth >= 840.dp || (maxWidth >= 720.dp && maxHeight < 520.dp)
        val tabletPortrait = !wideLayout && maxWidth >= 600.dp
        val shortLandscape = maxHeight < 420.dp
        val sidebarWidth = if (maxWidth >= 1024.dp) 388.dp else 336.dp

        if (wideLayout) {
            Row(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (view == JourneyView.GLOBE) globe() else LiveFlightMapCanvas(
                        origin = currentJourney.origin,
                        destination = currentJourney.destination,
                        actualDestination = currentJourney.actualDestination,
                        aircraftPosition = aircraftPosition,
                        aircraftHeading = aircraftHeading,
                        flownSegments = flownSegments,
                        routeBounds = routeBounds,
                        positionSource = source,
                        camera = camera,
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        utcEpochMs = globeInstant,
                        reducedMotion = reducedMotion,
                        description = mapDescription,
                        onUserGesture = { cameraMode = cameraModeAfterUserGesture(cameraMode) },
                        osmOverlay = osmController?.let { ctrl -> { cam, mod -> OsmBasemap(cam, ctrl, mod) } },
                        isSynthetic = isSynthetic
                    )
                    TopChromeOverlay(padH = 16, padV = 16)
                    if (view == JourneyView.MAP) FlightMapControls(
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        dayNightAvailable = globeInstant != null,
                        hasAircraft = aircraftPosition != null,
                        strings = strings,
                        onFollowAircraft = { cameraMode = JourneyCameraMode.FOLLOW_AIRCRAFT },
                        onFitRoute = { cameraMode = JourneyCameraMode.FIT_ROUTE },
                        onToggleDayNight = { showDayNight = !showDayNight },
                        horizontal = shortLandscape,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)
                    )
                    if (view == JourneyView.MAP) FlightTelemetryPill(
                        speedKmh = displayedSpeed,
                        altitudeMeters = displayedAlt,
                        unit = distanceUnit,
                        strings = strings,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 20.dp)
                    )
                    if (inGap) {
                        Surface(
                            modifier = Modifier.align(Alignment.Center).semantics { liveRegion = LiveRegionMode.Polite },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(strings.text("flight_journey.gap"), modifier = Modifier.padding(12.dp))
                        }
                    }
                }
                Column(
                    modifier = Modifier
                        .width(sidebarWidth)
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
                        onRetry = if (liveRefreshFailed) ({ reloadNonce++ }) else null,
                        onAirportClick = onAirportClick,
                        compact = false
                    )
                }
            }
        } else {
            val sheetLimit = (maxHeight - if (shortLandscape) 180.dp else 278.dp).coerceAtLeast(maxHeight * 0.30f)
            Column(modifier = Modifier.fillMaxSize()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    if (view == JourneyView.GLOBE) globe() else LiveFlightMapCanvas(
                        origin = currentJourney.origin,
                        destination = currentJourney.destination,
                        actualDestination = currentJourney.actualDestination,
                        aircraftPosition = aircraftPosition,
                        aircraftHeading = aircraftHeading,
                        flownSegments = flownSegments,
                        routeBounds = routeBounds,
                        positionSource = source,
                        camera = camera,
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        utcEpochMs = globeInstant,
                        reducedMotion = reducedMotion,
                        description = mapDescription,
                        onUserGesture = { cameraMode = cameraModeAfterUserGesture(cameraMode) },
                        osmOverlay = osmController?.let { ctrl -> { cam, mod -> OsmBasemap(cam, ctrl, mod) } },
                        isSynthetic = isSynthetic
                    )
                    TopChromeOverlay(padH = 12, padV = 10)
                    if (view == JourneyView.MAP) FlightMapControls(
                        cameraMode = cameraMode,
                        showDayNight = showDayNight,
                        dayNightAvailable = globeInstant != null,
                        hasAircraft = aircraftPosition != null,
                        strings = strings,
                        onFollowAircraft = { cameraMode = JourneyCameraMode.FOLLOW_AIRCRAFT },
                        onFitRoute = { cameraMode = JourneyCameraMode.FIT_ROUTE },
                        onToggleDayNight = { showDayNight = !showDayNight },
                        horizontal = shortLandscape,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = 10.dp, bottom = 12.dp)
                    )
                    if (view == JourneyView.MAP) FlightTelemetryPill(
                        speedKmh = displayedSpeed,
                        altitudeMeters = displayedAlt,
                        unit = distanceUnit,
                        strings = strings,
                        modifier = Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = if (shortLandscape) 176.dp else 68.dp, bottom = 12.dp)
                    )
                    if (inGap) {
                        Surface(
                            modifier = Modifier.align(Alignment.Center).semantics { liveRegion = LiveRegionMode.Polite },
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.surfaceContainerHigh
                        ) {
                            Text(strings.text("flight_journey.gap"), modifier = Modifier.padding(12.dp))
                        }
                    }
                }
                Box(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = if (tabletPortrait) 16.dp else 0.dp, vertical = if (tabletPortrait) 8.dp else 0.dp),
                    contentAlignment = Alignment.BottomCenter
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
                        onRetry = if (liveRefreshFailed) ({ reloadNonce++ }) else null,
                        onAirportClick = onAirportClick,
                        compact = true,
                        modifier = Modifier
                            .then(if (tabletPortrait) Modifier.widthIn(max = 560.dp) else Modifier.fillMaxWidth())
                            .heightIn(max = sheetLimit)
                            .verticalScroll(rememberScrollState())
                    )
                }
            }
        }
    }

    airportCardIata?.let { iata ->
        AirportChipDialog(iata, airportsByIata, strings) { airportCardIata = null }
    }
}

internal fun FlightJourneyDto.advanceEstimate(elapsedSeconds: Long): FlightJourneyDto {
    if (elapsedSeconds < 0 || (elapsedSeconds == 0L && actualArrivalUtc == null) ||
        isSynthetic || positionSource != PositionSource.ESTIMATED.name) return this
    val start = origin?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return this
    val end = effectiveDestination(this)?.let { GeoCoordinate.fromNullable(it.latitude, it.longitude) } ?: return this
    fun millis(value: String?) = value?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }
    val dep = millis(actualDepartureUtc ?: revisedDepartureUtc ?: scheduledDepartureUtc) ?: return this
    val arr = millis(actualArrivalUtc ?: revisedArrivalUtc ?: scheduledArrivalUtc) ?: return this
    val now = (millis(evaluatedAtUtc) ?: return this) + elapsedSeconds * 1000L
    if (arr <= dep || now < dep) return this
    val estimate = FlightJourneyEngine.estimateFromSchedule(start, end, dep, arr, now)
    val updatedPos = (currentPosition ?: FlightJourneyPositionDto(
        latitude = estimate.position.latitude,
        longitude = estimate.position.longitude,
        headingDegrees = estimate.headingDegrees
    )).copy(
        latitude = estimate.position.latitude,
        longitude = estimate.position.longitude,
        headingDegrees = estimate.headingDegrees
    )
    return copy(
        phase = if (now >= arr) {
            if (actualArrivalUtc != null) "LANDED" else "UNKNOWN"
        } else estimate.phase.name,
        currentPosition = updatedPos,
        progress = progress.copy(
            progressFraction = estimate.progressFraction,
            distanceTraveledKm = estimate.distanceTraveledKm,
            distanceRemainingKm = estimate.distanceRemainingKm,
            totalDistanceKm = estimate.totalDistanceKm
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
        modifier = modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("flight-detail-open-journey")
    ) {
        Icon(TripventoryIcons.Route, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(strings.text(UiTextFlightJourney.OPEN_ACTION))
    }
}
