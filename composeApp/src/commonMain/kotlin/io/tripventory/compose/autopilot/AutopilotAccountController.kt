package io.tripventory.compose.autopilot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.FlightApi
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.UiStrings
import io.tripventory.compose.autovisit.AutoVisitEngine
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.autovisit.TravelModeDuration
import io.tripventory.compose.explore.ExploreStateStore
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.CreateTravelTogetherInviteRequestDto
import io.tripventory.shared.api.CreateTravelTogetherShareRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.autopilot.*
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlin.math.round
import kotlin.time.Clock
import kotlin.time.Instant


/**
 * Account-scoped Autopilot orchestrator (replaces global `AutopilotUiState` singleton).
 *
 * Connects real production runtime dependencies:
 * - [AutopilotCaptureSession] (durable local tracks + optional cloud outbox + atomic finish)
 * - [AutoVisitEngine] (opt-in consents, kill switch, suppressions, arrival announcements)
 * - [AutopilotApi], [RoadTripApi], [FlightApi], [TravelDataApi]
 * - [ExploreStateStore] (real Want mutations & visit state)
 * - [PlaceOfflineCatalogue] & [AirportOfflineCatalogue] (local Radar, Discoveries, Flight Split)
 * - [OfflineRegionPackManager] (persisted SHA-256 verified first-party packs, zero CARTO tiles)
 * - [SmartFlightSplitEngine], [LiveTripScoringEngine], [TripRecapAndCoverageEngine], [TrackCleanupAndEditEngine]
 */
class AutopilotAccountController(
    val accountNamespace: String,
    private val scope: CoroutineScope,
    private val autopilotApi: AutopilotApi,
    private val roadTripApi: RoadTripApi,
    private val flightApi: FlightApi,
    private val travelDataApi: TravelDataApi,
    private val exploreStore: ExploreStateStore,
    private val placeCatalogue: PlaceOfflineCatalogue,
    private val airportCatalogue: AirportOfflineCatalogue,
    private val outbox: OfflineOutbox,
    private val localStorage: OfflineCacheStorage,
    private val autoVisitEngine: AutoVisitEngine?,
    private val rawLocationRecorder: DeviceLocationRecorder?,
    private val isWebPlatform: Boolean,
    private val languageTagProvider: () -> String,
    private val stringsProvider: () -> UiStrings,
    private val flushQueue: suspend () -> Unit,
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    private val scoringEngine = LiveTripScoringEngine()
    private val recapEngine = TripRecapAndCoverageEngine(scoringEngine)
    private val radarEngine = TravelRadarEngine()
    private var detailRevision = 0L

    private fun selectTripForDisplay(trip: RoadTripDto?) {
        detailRevision++
        if (trip?.id != selectedTrip?.id) {
            editDelegate.resetHistory()
            samples = emptyList()
            segments = emptyList()
        }
        selectedTrip = trip
    }
    private val flightSplitEngine = SmartFlightSplitEngine()
    val packManager = OfflineRegionPackManager(localStorage, accountNamespace)
    private val localPrefsStore = AutopilotLocalPreferencesStore(localStorage, accountNamespace)
    val discoveryProjector = AutopilotDiscoveryProjector(localStorage, accountNamespace, recapEngine)
    val flightCoordinator = AutopilotFlightCoordinator(flightSplitEngine)
    private val panelComputer = AutopilotPanelComputer(
        airportCatalogue, placeCatalogue, flightApi, scoringEngine, recapEngine, radarEngine, discoveryProjector
    )
    private var initialLoadDone = false
    private var observersStarted = false
    internal var lastStartJob: kotlinx.coroutines.Job? = null
    internal var lastActionJob: kotlinx.coroutines.Job? = null

    private var cachedAirportRefs: List<AirportGeoRef> = emptyList()
    private var cachedPlaceRefs: List<PlaceGeoRef> = emptyList()
    private var cachedAllPlaces: List<io.tripventory.shared.api.PlaceSnapshotEntryDto> = emptyList()
    private var cachedPlacesById: Map<String, io.tripventory.shared.api.PlaceSnapshotEntryDto> = emptyMap()
    private var cachedFlightWindows: List<ActiveFlightGeoWindow> = emptyList()
    private var cachedPlannedFlights by mutableStateOf<List<PlannedFlightWindow>>(emptyList())

    fun recordedFlightLabel(id: String?): String? {
        val flight = cachedPlannedFlights.singleOrNull { it.segmentId == id } ?: return null
        return "${flight.departureIata} → ${flight.arrivalIata}"
    }
    private var resolver: LocalGeoContextResolver = packManager.mergeIntoResolver(emptyList(), emptyList(), emptyList())

    val captureSession: AutopilotCaptureSession? = rawLocationRecorder?.let { recorder ->
        AutopilotCaptureSession(
            recorder = recorder,
            scope = scope,
            outbox = outbox,
            accountId = accountNamespace,
            localStorage = localStorage,
            contextResolverProvider = { resolver },
            onDeviceOnlyProvider = { prefs.onDeviceOnly },
            cloudTrackSyncProvider = { prefs.cloudTrackSync && consents.cloudTrackSync },
            clockMs = clockMs,
            onSamplePersisted = ::onLiveSample,
            flushQueue = flushQueue
        )
    }

    var consents by mutableStateOf(AutopilotConsentMatrix())
        private set
    var prefs by mutableStateOf(AutopilotPreferencesDto())
        private set
    var pendingPrefsSync by mutableStateOf(false)
        private set
    var privacyZones by mutableStateOf<List<io.tripventory.shared.autopilot.LocalPrivacyZone>>(emptyList())
        private set
    var suppressedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var incognitoPreset by mutableStateOf<IncognitoPreset?>(null)
        private set
    var cockpitOpen by mutableStateOf(false)
        private set
    var selectedTrip by mutableStateOf<RoadTripDto?>(null)
        private set
    var trips by mutableStateOf<List<RoadTripDto>>(emptyList())
        private set
    var segments by mutableStateOf<List<AutopilotSegment>>(emptyList())
        private set
    var samples by mutableStateOf<List<AutopilotSample>>(emptyList())
        private set
    var discoveries by mutableStateOf<List<ConfirmedDiscoveryFact>>(emptyList())
        private set
    var bestDiscovery by mutableStateOf<ConfirmedDiscoveryFact?>(null)
        private set
    var pendingUndoRetryIds by mutableStateOf<Set<String>>(discoveryProjector.pendingUndoRetries())
        private set
    var nearbyCandidates by mutableStateOf<List<RadarCandidate>>(emptyList())
        private set
    var scoreSummary by mutableStateOf<LiveTripScoreSummary?>(null)
        private set
    var dailyRecaps by mutableStateOf<List<DailyRecap>>(emptyList())
        private set
    var records by mutableStateOf<AutopilotRecordsSummary?>(null)
        private set
    var coverageReport by mutableStateOf<RegionalCoverageReport?>(null)
        private set
    var flightSplitPrompt by mutableStateOf<FlightSplitOutcome?>(null)
        private set
    var shares by mutableStateOf<List<TravelTogetherShareDto>>(emptyList())
        private set
    var latestInvite by mutableStateOf<TravelTogetherInviteResponseDto?>(null)
        private set
    var installedPacks by mutableStateOf<List<InstalledPackRecord>>(packManager.installedPacks())
        private set
    var availablePacks by mutableStateOf<List<OfflineRegionPackManifest>>(packManager.availablePacks())
        private set
    var lastError by mutableStateOf<String?>(null)
        private set
    var statusNotice by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    private val editDelegate: AutopilotSegmentEditDelegate = AutopilotSegmentEditDelegate(
        scope = scope,
        autopilotApi = autopilotApi,
        captureSession = captureSession,
        effectiveSegments = ::effectiveSegments,
        selectedTripProvider = { selectedTrip },
        activeTripTitleProvider = { activeTripTitle },
        canSyncCloud = { tripId ->
            !prefs.onDeviceOnly && prefs.cloudTrackSync && consents.cloudTrackSync && captureSession?.isTripLocalOnly(tripId) != true
        },
        clockMs = clockMs,
        onSegmentsUpdated = { updated ->
            detailRevision++
            segments = updated
        },
        onReloadAfterTopology = { tripId ->
            trips = mergeLocalAndRemoteTrips(runCatching { roadTripApi.list() }.getOrDefault(emptyList()))
            val refreshed = trips.firstOrNull { it.id == tripId } ?: trips.firstOrNull()
            if (refreshed != null) loadTripDetails(refreshed)
        },
        onError = { lastError = it },
        onRecomputePanels = ::recomputeDerivedPanels
    )

    internal val flightSplitRunner: AutopilotFlightSplitRunner = AutopilotFlightSplitRunner(
        accountNamespace = accountNamespace,
        scope = scope,
        localStorage = localStorage,
        autopilotApi = autopilotApi,
        roadTripApi = roadTripApi,
        flightCoordinator = flightCoordinator,
        captureSession = captureSession,
        isWebPlatform = isWebPlatform,
        consentsProvider = { consents },
        prefsProvider = { prefs },
        incognitoProvider = { incognitoPreset },
        plannedFlightsProvider = { cachedPlannedFlights },
        selectedTripIdProvider = { selectedTrip?.id },
        languageTagProvider = languageTagProvider,
        stringsProvider = stringsProvider,
        clockMs = clockMs,
        onSelectTrip = ::selectTripForDisplay,
        onRefreshTrips = { excludeIds ->
            trips = mergeLocalAndRemoteTrips(trips.filterNot { it.id in excludeIds })
        },
        onSetTrackView = { s, segs -> samples = s; segments = segs },
        onBusyChanged = { busy = it },
        onError = { lastError = it },
        onRecomputePanels = ::recomputeDerivedPanels,
        onPromptCleared = { flightSplitPrompt = null }
    )

    val canUndoEdit: Boolean
        get() = editDelegate.canUndoEdit
    val topologyConflictMessage: String?
        get() = editDelegate.topologyConflictMessage
    val lastStartedNextLegTitle: String?
        get() = flightSplitRunner.lastStartedNextLegTitle
    val handoffStore: AutopilotFlightHandoffStore
        get() = flightSplitRunner.handoffStore

    val isRecordingActive: Boolean
        get() = captureSession?.running == true

    val isPaused: Boolean
        get() = captureSession?.intent == io.tripventory.shared.autopilot.AutopilotIntent.PAUSED

    val isWaitingForFix: Boolean
        get() = captureSession?.waitingForFix == true

    val isRecordingFlight: Boolean
        get() {
            val session = captureSession ?: return false
            if (!session.running) return false
            if (session.currentMode == AutopilotMode.PLANE) return true
            val lastFix = session.currentSamples.lastOrNull() ?: return false
            return cachedFlightWindows.any {
                lastFix.epochMillis in it.departureEpochMillis..it.arrivalEpochMillis && (lastFix.speedMps ?: 0.0) >= 60.0
            }
        }

    val isNoGpsSignal: Boolean
        get() {
            val session = captureSession ?: return false
            if (!session.running) return false
            if (session.waitingForFix) return true
            val lastFix = session.currentSamples.lastOrNull() ?: return true
            return (clockMs() - lastFix.epochMillis) > 120_000L
        }

    val hasPendingFlightConfirmation: Boolean
        get() = flightSplitPrompt is FlightSplitOutcome.CandidatePrompt

    val activeTripTitle: String
        get() = selectedTrip?.title?.takeIf { it.isNotBlank() }
            ?: captureSession?.trip?.title?.takeIf { it.isNotBlank() }
            ?: ""

    val activeDistanceKm: Double
        get() = round((effectiveSegments().filterNot { it.isPrivate }.sumOf { it.distanceMeters } / 1000.0) * 100.0) / 100.0

    val activeDiscoveryCount: Int
        get() = discoveries.count { it.confirmed && !it.isAirportOnly }

    val suppressedCount: Int
        get() = suppressedIds.size

    fun effectiveSegments(): List<AutopilotSegment> =
        captureSession?.takeIf { it.trip?.id == selectedTrip?.id || selectedTrip == null }?.liveSegments?.takeIf { it.isNotEmpty() }
            ?: segments

    fun effectiveSamples(): List<AutopilotSample> =
        captureSession?.takeIf { it.trip?.id == selectedTrip?.id || selectedTrip == null }?.currentSamples?.takeIf { it.isNotEmpty() }
            ?: samples

    init {
        localPrefsStore.loadConsents()?.let { storedConsents ->
            consents = storedConsents
        }
        localPrefsStore.loadPrefs()?.let { (storedPrefs, pending) ->
            prefs = storedPrefs
            pendingPrefsSync = pending
            consents = consents.copy(
                cloudTrackSync = storedPrefs.cloudTrackSync && !storedPrefs.onDeviceOnly,
                smartAlerts = storedPrefs.smartAlerts
            )
        }
        val storedZones = localPrefsStore.loadPrivacyZones()
        if (storedZones.isNotEmpty()) {
            privacyZones = storedZones
            captureSession?.setPrivacyZones(storedZones)
        }
        val localTrips = captureSession?.listLocalTrips().orEmpty()
        if (localTrips.isNotEmpty()) trips = localTrips
    }

    suspend fun ensureLoaded() {
        startReactiveObservers()
        if (initialLoadDone) return
        initialLoadDone = true
        loadInitial()
    }

    fun startReactiveObservers() {
        if (observersStarted) return
        observersStarted = true
        autoVisitEngine?.let { engine ->
            scope.launch {
                engine.snapshot.collect { snapshot ->
                    val session = captureSession
                    val active = session?.trip
                    if (session != null && active != null && session.running && incognitoPreset == null) {
                        for (arrival in snapshot.arrivals) {
                            discoveryProjector.captureArrival(arrival, active, trips, session.currentSamples,
                                session.liveSegments, privacyZones, cachedPlacesById[arrival.placeId],
                                exploreStore.snapshot.value.state)
                        }
                    }
                    recomputeDerivedPanels()
                }
            }
        }
        scope.launch {
            exploreStore.snapshot.collect { recomputeDerivedPanels() }
        }
    }

    private fun refreshRecordingResolver() {
        val windows = if (consents.landingDetection && consents.exactTrackRecording) cachedFlightWindows else emptyList()
        resolver = packManager.mergeIntoResolver(cachedAirportRefs, cachedPlaceRefs, windows)
    }

    internal fun seedPlannedFlightsForSession(flights: List<PlannedFlightWindow>) {
        cachedPlannedFlights = flights
        cachedFlightWindows = flights.map {
            ActiveFlightGeoWindow(it.segmentId, it.scheduledDepartureMs, it.scheduledArrivalMs, it.departureIata, it.arrivalIata)
        }
        refreshRecordingResolver()
    }

    private fun mergeLocalAndRemoteTrips(remoteTrips: List<RoadTripDto>): List<RoadTripDto> {
        val localTrips = captureSession?.listLocalTrips().orEmpty()
        if (localTrips.isEmpty()) return remoteTrips
        val byId = LinkedHashMap<String, RoadTripDto>()
        localTrips.forEach { byId[it.id] = it }
        remoteTrips.forEach { remote ->
            val local = byId[remote.id]
            byId[remote.id] = if (local != null && local.trackPointCount > remote.trackPointCount) {
                remote.copy(trackPointCount = local.trackPointCount, lastSequenceNo = local.lastSequenceNo ?: remote.lastSequenceNo)
            } else {
                remote
            }
        }
        return byId.values.toList()
    }

    suspend fun loadInitial() {
        runCatching {
            val loadedPrefs = if (pendingPrefsSync) {
                autopilotApi.updatePreferences(prefs).also {
                    pendingPrefsSync = false
                    localPrefsStore.savePrefs(it, pendingRemoteSync = false)
                }
            } else {
                autopilotApi.getPreferences().also {
                    localPrefsStore.savePrefs(it, pendingRemoteSync = false)
                }
            }
            prefs = loadedPrefs
            consents = consents.copy(
                cloudTrackSync = loadedPrefs.cloudTrackSync && !loadedPrefs.onDeviceOnly,
                smartAlerts = loadedPrefs.smartAlerts
            )
        }
        runCatching {
            val status = autopilotApi.getAutoVisitStatus()
            suppressedIds = autopilotApi.listSuppressions().mapTo(mutableSetOf()) { it.geoEntityId }
            consents = consents.copy(
                foregroundAutoVisits = status.foregroundEnabled && !status.revoked,
                backgroundTravelMode = status.backgroundEndsAt != null && !status.revoked,
                consentEpochRevision = status.epochRevision
            )
        }
        val remoteTrips = runCatching { roadTripApi.list() }.getOrDefault(emptyList())
        val mergedTrips = mergeLocalAndRemoteTrips(remoteTrips)
        trips = mergedTrips
        if (selectedTrip == null && mergedTrips.isNotEmpty()) {
            selectedTrip = mergedTrips.first()
        }
        runCatching { shares = autopilotApi.listShares() }
        loadOfflineCatalogues()
        flightSplitRunner.recoverPendingHandoffs()
        recomputeDerivedPanels()
    }

    private suspend fun loadOfflineCatalogues() {
        val loaded = panelComputer.loadCatalogues()
        cachedAirportRefs = loaded.airportRefs
        cachedAllPlaces = loaded.allPlaces
        cachedPlacesById = loaded.placesById
        cachedPlaceRefs = loaded.placeRefs
        cachedPlannedFlights = loaded.plannedFlights
        cachedFlightWindows = loaded.flightWindows
        refreshRecordingResolver()
    }

    suspend fun loadTripDetails(trip: RoadTripDto) {
        selectTripForDisplay(trip)
        val revision = detailRevision
        samples = emptyList()
        segments = emptyList()
        val local = captureSession?.loadLocalTrack(trip.id)
        if (local != null && (local.first.isNotEmpty() || local.second.isNotEmpty())) {
            samples = local.first
            segments = local.second
        }
        if (captureSession?.isTripLocalOnly(trip.id) == true) {
            recomputeDerivedPanels()
            return
        }
        if (samples.isEmpty()) {
            runCatching {
                val detail = roadTripApi.get(trip.id)
                if (revision != detailRevision || selectedTrip?.id != trip.id) return
                if (detail.trackPoints.isNotEmpty()) {
                    samples = detail.trackPoints.map { pt ->
                        AutopilotSample(
                            sampleId = pt.clientSampleId,
                            sessionId = trip.id,
                            accountId = accountNamespace,
                            sequenceNo = pt.sequenceNo,
                            epochMillis = parseInstantMs(pt.recordedAt) ?: 0L,
                            zoneId = "UTC",
                            localDate = pt.recordedAt.take(10),
                            latitude = pt.latitude,
                            longitude = pt.longitude,
                            accuracyMeters = pt.accuracyMeters,
                            altitudeMeters = pt.altitudeMeters,
                            speedMps = pt.speedMetersPerSecond,
                            headingDeg = pt.headingDegrees,
                            discontinuityBefore = pt.discontinuityBefore
                        )
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
        }
        runCatching {
            val remoteSegs = autopilotApi.listSegments(trip.id)
            if (revision != detailRevision || selectedTrip?.id != trip.id) return
            if (remoteSegs.isNotEmpty()) {
                val remote = remoteSegs.map { it.toDomainSegment() }
                // A server split marker (sequence 0..0) is not recorded flight geometry.
                // Keep all privacy masks, even when the remote response only contains a marker.
                val recorded = remote.filterNot {
                    !it.isPrivate && it.mode == AutopilotMode.PLANE && it.reason == "SMART_FLIGHT_SPLIT" &&
                        it.startSequenceNo == 0L && it.endSequenceNo == 0L
                }
                val masks = (segments + recorded).filter { it.isPrivate }.distinct()
                val authoritative = recorded.filterNot { it.isPrivate }
                val observed = if (segments.isEmpty() && samples.isNotEmpty() &&
                    authoritative.all { it.reason == "SMART_FLIGHT_SPLIT" }) {
                    val hints = samples.associate { it.sampleId to resolver.resolve(it) }
                    io.tripventory.shared.autopilot.TransportClassifier().segment(trip.id, samples, hints)
                } else segments.filterNot { it.isPrivate }
                segments = (authoritative + observed.filter { leg ->
                    authoritative.none { it.startSequenceNo <= leg.endSequenceNo && it.endSequenceNo >= leg.startSequenceNo }
                } + masks).sortedBy { it.startSequenceNo }
            }
            if (segments.isEmpty() && samples.isNotEmpty()) {
                val hints = samples.associate { it.sampleId to resolver.resolve(it) }
                segments = io.tripventory.shared.autopilot.TransportClassifier().segment(trip.id, samples, hints)
            }
        }.onFailure { if (it is CancellationException) throw it }
        if (revision != detailRevision || selectedTrip?.id != trip.id) return
        recomputeDerivedPanels()
    }

    fun selectProfile(profile: AutopilotProfile) {
        captureSession?.selectProfile(profile)
        val prev = prefs
        val updated = prev.copy(profile = profile.name)
        prefs = updated
        scope.launch {
            runCatching { autopilotApi.updatePreferences(updated) }
                .onFailure {
                    if (it is CancellationException) throw it
                    prefs = prev
                    lastError = it.message
                }
        }
    }

    fun saveConsentsAndStart(matrix: AutopilotConsentMatrix) {
        lastError = null
        statusNotice = null
        val targetPrefs = prefs.copy(
            enabled = matrix.anyActive,
            onDeviceOnly = !matrix.cloudTrackSync,
            cloudTrackSync = matrix.cloudTrackSync,
            smartAlerts = matrix.smartAlerts
        )
        // Always update & persist local state FIRST so offline cold-start never blocks on the network.
        prefs = targetPrefs
        val persistedConsents = matrix.copy(consentedAtMs = clockMs(), revokedAtMs = null)
        consents = persistedConsents
        localPrefsStore.saveConsents(persistedConsents)
        refreshRecordingResolver()
        localPrefsStore.savePrefs(targetPrefs, pendingRemoteSync = true)
        pendingPrefsSync = true

        if (isWebPlatform) {
            // On web, persist preferences/consents honestly without pretending native GPS runs.
            scope.launch {
                runCatching {
                    val saved = autopilotApi.updatePreferences(targetPrefs)
                    prefs = saved
                    pendingPrefsSync = false
                    localPrefsStore.savePrefs(saved, pendingRemoteSync = false)
                }.onFailure { if (it is CancellationException) throw it; lastError = it.message }
            }
            return
        }
        val session = captureSession
        if (session == null) {
            lastError = "Location recorder is unavailable on this device."
            return
        }
        // Live exactTrackRecording cutoff: halt track capture immediately without killing other consented modes.
        if (!matrix.exactTrackRecording && session.running) {
            session.pause()
        }
        lastStartJob = scope.launch {
            busy = true
            try {
                // Apply independent AutoVisitEngine consents locally FIRST without blocking on server
                // or letting an auto-visit error silently block exactTrackRecording.
                val autoVisitError = runCatching {
                    autoVisitEngine?.setForegroundEnabled(matrix.foregroundAutoVisits)
                    if (matrix.backgroundTravelMode) {
                        val dur = when (matrix.travelModeDurationDays) {
                            1 -> TravelModeDuration.TODAY
                            30 -> TravelModeDuration.MONTH
                            null -> TravelModeDuration.UNTIL_OFF
                            else -> TravelModeDuration.WEEK
                        }
                        autoVisitEngine?.startTravelMode(dur)
                    } else {
                        autoVisitEngine?.stopTravelMode()
                    }
                }.exceptionOrNull()
                if (autoVisitError is CancellationException) throw autoVisitError
                if (autoVisitError != null) {
                    lastError = autoVisitError.message ?: autoVisitError::class.simpleName
                }
                if (targetPrefs.onDeviceOnly || !targetPrefs.cloudTrackSync) {
                    session.enforceOnDeviceOnlyPurge()
                }
                if (matrix.exactTrackRecording) {
                    if (flightSplitRunner.splitPending || flightSplitRunner.recoverPendingHandoffs()) return@launch
                    var localOnly = targetPrefs.onDeviceOnly || !targetPrefs.cloudTrackSync
                    val created = session.trip ?: if (!targetPrefs.onDeviceOnly && targetPrefs.cloudTrackSync) {
                        runCatching { roadTripApi.startRecording(StartRoadTripRecordingRequestDto(travelMode = "CAR")) }
                            .getOrElse {
                                if (it is CancellationException) throw it
                                localOnly = true
                                localOnlyTripDto(clockMs())
                            }
                    } else {
                        localOnlyTripDto(clockMs())
                    }
                    selectTripForDisplay(created)
                    session.localTrackStore.ensureTripRegistered(created, localOnly, clockMs())
                    trips = mergeLocalAndRemoteTrips(trips.filterNot { it.id == created.id })
                    session.restore(created)
                    session.begin(languageTagProvider(), stringsProvider())
                    if (session.running) {
                        cockpitOpen = true
                    } else {
                        lastError = session.message ?: lastError
                    }
                }
                // Best-effort async remote prefs sync (never blocks or fails local capture offline).
                runCatching {
                    val saved = autopilotApi.updatePreferences(targetPrefs)
                    prefs = saved
                    pendingPrefsSync = false
                    localPrefsStore.savePrefs(saved, pendingRemoteSync = false)
                }.onFailure { if (it is CancellationException) throw it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e::class.simpleName
            } finally {
                busy = false
                recomputeDerivedPanels()
            }
        }
    }

    fun addPrivacyZone(label: String, latitude: Double, longitude: Double, radiusMeters: Double = 250.0) {
        if (!latitude.isFinite() || !longitude.isFinite() || !radiusMeters.isFinite() || radiusMeters <= 0.0) return
        val zone = io.tripventory.shared.autopilot.LocalPrivacyZone(
            id = "pz-${clockMs()}-${privacyZones.size}",
            localLabel = label.trim().ifBlank { "Private zone" },
            centerLat = latitude,
            centerLon = longitude,
            radiusMeters = radiusMeters.coerceIn(50.0, 10_000.0)
        )
        val updated = privacyZones + zone
        privacyZones = updated
        localPrefsStore.savePrivacyZones(updated)
        captureSession?.setPrivacyZones(updated)
        scope.launch { recomputeDerivedPanels() }
    }

    fun removePrivacyZone(zoneId: String) {
        val updated = privacyZones.filterNot { it.id == zoneId }
        privacyZones = updated
        localPrefsStore.savePrivacyZones(updated)
        captureSession?.setPrivacyZones(updated)
        scope.launch { recomputeDerivedPanels() }
    }

    fun togglePause() {
        val session = captureSession ?: return
        if (session.running) {
            session.pause()
        } else if (session.trip != null) {
            session.begin(languageTagProvider(), stringsProvider())
            if (!session.running) lastError = session.message
        }
    }

    fun finishTrip() {
        val session = captureSession ?: return
        if (flightSplitRunner.splitPending || session.trip?.id?.let { flightSplitRunner.retrySplitIfPending(it) } == true) return
        val activeId = session.trip?.id
        scope.launch {
            busy = true; lastError = null
            try {
                session.finish(roadTripApi)
                if (activeId != null) {
                    flightSplitRunner.handoffStore.clear(activeId)
                    flightSplitRunner.clearLegacyKey(activeId)
                }
                trips = mergeLocalAndRemoteTrips(runCatching { roadTripApi.list() }.getOrDefault(emptyList()))
                cockpitOpen = false
                recomputeDerivedPanels()
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { lastError = e.message }
            finally { busy = false }
        }
    }

    fun openCockpit() {
        cockpitOpen = true
        scope.launch {
            ensureLoaded()
            if (trips.isEmpty()) trips = mergeLocalAndRemoteTrips(runCatching { roadTripApi.list() }.getOrDefault(emptyList()))
            val active = selectedTrip ?: trips.firstOrNull()
            if (active != null) loadTripDetails(active) else recomputeDerivedPanels()
        }
    }

    fun closeCockpit() { cockpitOpen = false }

    fun openTrip(trip: RoadTripDto) {
        scope.launch { loadTripDetails(trip); cockpitOpen = true }
    }

    fun saveWant(geoEntityId: String) {
        scope.launch {
            runCatching {
                exploreStore.enqueueWant(geoEntityId, WantAction.SET)
                statusNotice = "Saved to Want list"
                recomputeDerivedPanels()
            }.onFailure { if (it is CancellationException) throw it; lastError = it.message }
        }
    }

    /**
     * R05 episode-scoped Undo:
     * - Operates ONLY on the specific authorized automatic/suggestion episode (`visitId` / `suggestionId` / `episodeId`).
     * - NEVER deletes a manual visit or silently hides an item when the backend delete fails.
     * - Only adds to `suppressedIds` when [suppressFuture] is explicitly requested.
     */
    fun undoDiscoveryEpisode(fact: ConfirmedDiscoveryFact, suppressFuture: Boolean = false) {
        val epId = fact.episodeId ?: fact.visitId?.let { "arr-$it" } ?: fact.suggestionId?.let { "sug-$it" }
        val isManual = fact.source == "MANUAL" || fact.source == "MANUAL_CHECKIN"
        if (isManual || (fact.visitId == null && fact.suggestionId == null && epId == null)) {
            lastError = "Only automatic visit detections or pending suggestions can be undone here."
            return
        }
        lastActionJob = scope.launch {
            runCatching {
                val visitId = fact.visitId
                val suggestionId = fact.suggestionId
                if (visitId != null) {
                    travelDataApi.deleteVisit(visitId)
                    runCatching { exploreStore.refresh() }
                }
                if (suggestionId != null) {
                    autoVisitEngine?.dismissSuggestion(suggestionId)
                }
                if (epId != null) {
                    discoveryProjector.markEpisodeUndone(epId)
                    pendingUndoRetryIds = discoveryProjector.pendingUndoRetries()
                }
                if (suppressFuture) {
                    suppressedIds = suppressedIds + fact.geoEntityId
                }
                recomputeDerivedPanels()
            }.onFailure { err ->
                if (err is CancellationException) throw err
                if (epId != null) {
                    discoveryProjector.markPendingUndoRetry(epId)
                    pendingUndoRetryIds = discoveryProjector.pendingUndoRetries()
                }
                lastError = err.message ?: "Undo failed; item kept for retry."
            }
        }
    }

    fun splitSegment(segmentId: String) = editDelegate.splitSegment(segmentId)
    fun mergePrevious(segmentId: String) = editDelegate.mergePrevious(segmentId)
    fun toggleSegmentPrivate(segmentId: String) = editDelegate.toggleSegmentPrivate(segmentId)
    fun overrideSegmentMode(segmentId: String, mode: AutopilotMode) = editDelegate.overrideSegmentMode(segmentId, mode)
    fun splitTripAtSample(sample: AutopilotSample, newTripTitle: String? = null) = editDelegate.splitTripAtSample(sample, newTripTitle)
    fun mergeSelectedTripWith(otherTrip: RoadTripDto, mergedTitle: String? = null) = editDelegate.mergeSelectedTripWith(otherTrip, mergedTitle)
    fun undoLastEdit() = editDelegate.undoLastEdit()

    fun reloadSelectedTrip() {
        editDelegate.clearConflict()
        lastError = null
        val cur = selectedTrip ?: return
        scope.launch {
            trips = mergeLocalAndRemoteTrips(runCatching { roadTripApi.list() }.getOrDefault(emptyList()))
            val refreshed = trips.firstOrNull { it.id == cur.id } ?: cur
            loadTripDetails(refreshed)
        }
    }

    private var refreshJob: kotlinx.coroutines.Job? = null
    private var refreshRequested = false
    private fun scheduleGpsRefresh() {
        refreshRequested = true
        if (refreshJob?.isActive == true) return
        refreshJob = scope.launch {
            while (refreshRequested) {
                kotlinx.coroutines.delay(250)
                refreshRequested = false
                recomputeDerivedPanels()
            }
        }
    }

    internal fun onLiveSample(sample: AutopilotSample) {
        val session = captureSession ?: return
        val tripId = session.trip?.id ?: return
        if (!session.running || sample.sessionId != tripId || flightSplitRunner.splitPending) return
        scheduleGpsRefresh()
        if (!consents.landingDetection) return
        val result = flightCoordinator.evaluate(
            activeTripId = tripId,
            plannedFlights = cachedPlannedFlights,
            policy = runCatching { FlightSplitPolicy.valueOf(prefs.flightSplitPolicy) }.getOrDefault(FlightSplitPolicy.ASK_WHEN_AMBIGUOUS),
            autoFinishEnabled = prefs.autoFinishOnFlight,
            autoStartNextTripEnabled = prefs.autoStartAfterFlight,
            latestSample = sample,
            recentSamples = session.currentSamples,
            nowMs = sample.epochMillis
        )
        handleFlightEvaluationResult(result)
    }

    fun evaluateFlights(
        departureEvidenceAtMs: Long? = null,
        landingFixAtMs: Long? = null,
        latestSample: AutopilotSample? = null,
        airplaneModeActive: Boolean = false
    ) {
        val session = captureSession ?: return
        val tripId = session.trip?.id ?: return
        val policy = runCatching { FlightSplitPolicy.valueOf(prefs.flightSplitPolicy) }.getOrDefault(FlightSplitPolicy.ASK_WHEN_AMBIGUOUS)
        if (!consents.landingDetection || !session.running || flightSplitRunner.splitPending || (latestSample != null && latestSample.sessionId != tripId)) return
        val curSamples = session.currentSamples
        val result = flightCoordinator.evaluate(
            activeTripId = tripId,
            plannedFlights = cachedPlannedFlights,
            policy = policy,
            autoFinishEnabled = prefs.autoFinishOnFlight,
            autoStartNextTripEnabled = prefs.autoStartAfterFlight,
            latestSample = latestSample ?: curSamples.lastOrNull(),
            recentSamples = curSamples,
            nowMs = latestSample?.epochMillis ?: curSamples.lastOrNull()?.epochMillis ?: clockMs(),
            airplaneModeActive = airplaneModeActive,
            explicitDepartureEvidenceMs = departureEvidenceAtMs,
            explicitLandingFixMs = landingFixAtMs
        )
        handleFlightEvaluationResult(result)
    }

    private fun handleFlightEvaluationResult(result: FlightEvaluationResult) {
        flightSplitRunner.promptTripId = captureSession?.trip?.id
        when (val outcome = result.outcome) {
            is FlightSplitOutcome.NoSplit -> flightSplitPrompt = null
            is FlightSplitOutcome.CandidatePrompt -> flightSplitPrompt = outcome
            is FlightSplitOutcome.SplitExecuted -> {
                if (result.shouldAutoExecute && result.idempotencyKey != null) {
                    executeFlightSplit(
                        flightSegmentId = outcome.linkedFlightSegmentId,
                        finishAtMs = outcome.finishedAtMs,
                        startNext = outcome.nextTripId != null,
                        nextTripStartAtMs = outcome.nextTripStartedAtMs
                    )
                } else {
                    flightSplitPrompt = outcome
                }
            }
        }
    }

    fun executeFlightSplit(
        flightSegmentId: String,
        finishAtMs: Long,
        startNext: Boolean,
        nextTripStartAtMs: Long? = null
    ) = flightSplitRunner.executeFlightSplit(flightSegmentId, finishAtMs, startNext, nextTripStartAtMs)

    private val prefWrites = kotlinx.coroutines.sync.Mutex()

    fun updatePreferences(updated: AutopilotPreferencesDto) {
        val normalized = if (updated.onDeviceOnly) updated.copy(cloudTrackSync = false) else updated
        prefs = normalized
        pendingPrefsSync = true
        localPrefsStore.savePrefs(normalized, pendingRemoteSync = true)
        if (normalized.flightSplitPolicy == "SINGLE_JOURNEY_UNTIL_RETURN") flightSplitPrompt = null
        consents = consents.copy(
            cloudTrackSync = normalized.cloudTrackSync && !normalized.onDeviceOnly,
            smartAlerts = normalized.smartAlerts
        )
        scope.launch {
            try {
                if (normalized.onDeviceOnly) {
                    captureSession?.enforceOnDeviceOnlyPurge()
                }
                prefWrites.lock()
                try {
                    if (prefs != normalized) return@launch
                    val saved = autopilotApi.updatePreferences(normalized)
                    if (prefs == normalized) {
                        localPrefsStore.savePrefs(saved, pendingRemoteSync = false)
                        prefs = saved
                        pendingPrefsSync = false
                    }
                } finally {
                    prefWrites.unlock()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (prefs == normalized) lastError = e.message
            }
        }
    }

    fun activateIncognito(preset: IncognitoPreset) {
        incognitoPreset = preset
        val endOfDayMs = clockMs() + 12L * 3_600_000L
        captureSession?.enterIncognito(preset, endOfDayMs)
    }

    fun clearIncognito() {
        incognitoPreset = null
        captureSession?.exitIncognito(resumeRecording = false)
    }

    fun resetSuppressions() {
        scope.launch {
            try {
                val ids = suppressedIds.toList()
                autopilotApi.resetSuppressions()
                ids.forEach { id -> autoVisitEngine?.resetSuppression(id) }
                suppressedIds = emptySet()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message
            }
        }
    }

    fun revokeAll() {
        scope.launch {
            // Always revoke locally FIRST so offline/500 backend errors can never keep local capture active.
            captureSession?.pause()
            consents = AutopilotConsentMatrix(revokedAtMs = clockMs())
            localPrefsStore.clearConsents()
            refreshRecordingResolver()
            flightSplitRunner.clearAllForAccount()
            captureSession?.enforceOnDeviceOnlyPurge()
            runCatching { autoVisitEngine?.revoke() }
            prefs = prefs.copy(enabled = false, cloudTrackSync = false, onDeviceOnly = true, smartAlerts = false)
            incognitoPreset = null
            cockpitOpen = false
            try {
                autopilotApi.revokeAllAutoVisits()
                shares.filterNot { it.revoked }.forEach { s ->
                    runCatching { autopilotApi.revokeShare(s.id) }
                }
                shares = shares.map { it.copy(revoked = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = "Local capture stopped; server revocation pending: ${e.message}"
            }
        }
    }

    fun createTogetherShareAndInvite(title: String, livePositionEnabled: Boolean = false, onInviteReady: (TravelTogetherInviteResponseDto) -> Unit = {}) {
        val tripId = selectedTrip?.id
        scope.launch {
            busy = true
            lastError = null
            try {
                val share = autopilotApi.createShare(
                    CreateTravelTogetherShareRequestDto(
                        tripId = tripId,
                        title = title.ifBlank { activeTripTitle.ifBlank { "Shared trip" } },
                        scope = "TRIP",
                        livePositionEnabled = livePositionEnabled,
                        expiresInHours = 168
                    )
                )
                val invite = autopilotApi.createInvite(
                    share.id,
                    CreateTravelTogetherInviteRequestDto(role = "OBSERVER", expiresInHours = 72)
                )
                shares = listOf(share) + shares.filterNot { it.id == share.id }
                latestInvite = invite
                onInviteReady(invite)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message
            } finally {
                busy = false
            }
        }
    }

    fun revokeTogetherShare(shareId: String) {
        scope.launch {
            runCatching {
                autopilotApi.revokeShare(shareId)
                shares = shares.map { if (it.id == shareId) it.copy(revoked = true) else it }
                if (latestInvite?.shareId == shareId) latestInvite = null
            }.onFailure { if (it is CancellationException) throw it; lastError = it.message }
        }
    }

    suspend fun loadPublicTogetherView(token: String): Result<PublicTravelTogetherViewDto> =
        runCatching { autopilotApi.readPublicShare(token) }

    fun installOfflinePack(packId: String, freeStorageBytes: Long? = PlatformStorageProbe.availableBytes()) {
        val result = runCatching {
            packManager.installBundledPack(packId, freeStorageBytes ?: Long.MAX_VALUE / 4L, clockMs())
        }.getOrElse { lastError = it.message ?: "Offline pack storage write failed"; return }
        installedPacks = packManager.installedPacks()
        availablePacks = packManager.availablePacks()
        refreshRecordingResolver()
        if (result.state != io.tripventory.shared.autopilot.PackInstallState.INSTALLED) {
            lastError = "Offline pack install status: ${result.state.name}"
        }
    }

    fun rollbackOfflinePack(packId: String) {
        packManager.rollback(packId); installedPacks = packManager.installedPacks()
        refreshRecordingResolver()
    }

    fun removeOfflinePack(packId: String) {
        packManager.remove(packId); installedPacks = packManager.installedPacks()
        refreshRecordingResolver()
    }

    fun exportMedia(aspectRatio: String, durationSeconds: Int, style: String, onDone: (Result<String>) -> Unit = {}) {
        val segs = effectiveSegments()
        val tripId = selectedTrip?.id ?: captureSession?.trip?.id
        val samps = tripId?.let { captureSession?.loadAllDurableSamples(it) }?.takeIf { it.isNotEmpty() } ?: effectiveSamples()
        val disc = discoveries; val zones = privacyZones; val title = activeTripTitle.ifBlank { "Tripventory" }
        scope.launch {
            val result = runCatching {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    AutopilotMediaExporter.export(title, segs, samps, disc, aspectRatio, durationSeconds, style, zones)
                }
            }
            result.onSuccess { statusNotice = it }.onFailure { lastError = it.message }
            onDone(result)
        }
    }

    fun cancelExport() { AutopilotMediaExporter.cancel() }

    private suspend fun recomputeDerivedPanels() {
        if (cachedAllPlaces.isEmpty()) {
            val loaded = runCatching { placeCatalogue.all() }.getOrDefault(emptyList())
            if (loaded.isNotEmpty()) { cachedAllPlaces = loaded; cachedPlacesById = loaded.associateBy { it.geoEntityId } }
        }
        val packCountries = installedPacks.flatMap { rec -> packManager.readInstalledPayload(rec.manifest.packId)?.countryCodes.orEmpty() }.toSet()
        val out = panelComputer.compute(
            trip = selectedTrip ?: captureSession?.trip,
            curSegs = effectiveSegments(),
            curSamples = effectiveSamples(),
            allPlaces = cachedAllPlaces,
            placesById = cachedPlacesById,
            explore = exploreStore.snapshot.value.state,
            arrivals = autoVisitEngine?.snapshot?.value?.arrivals.orEmpty(),
            suggestions = autoVisitEngine?.snapshot?.value?.suggestions.orEmpty(),
            suppressedIds = suppressedIds,
            privacyZones = privacyZones,
            packCountries = packCountries,
            trips = trips,
            currentMode = captureSession?.currentMode ?: AutopilotMode.CAR,
            nowMs = clockMs()
        )
        nearbyCandidates = out.nearbyCandidates
        discoveries = out.discoveries
        bestDiscovery = out.bestDiscovery
        pendingUndoRetryIds = out.pendingUndoRetryIds
        scoreSummary = out.scoreSummary
        records = out.records
        dailyRecaps = out.dailyRecaps
        coverageReport = out.coverageReport
    }
}
