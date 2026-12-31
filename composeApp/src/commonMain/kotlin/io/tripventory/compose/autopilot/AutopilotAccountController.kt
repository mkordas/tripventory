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
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.PublicTravelTogetherViewDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.api.StartRoadTripRecordingRequestDto
import io.tripventory.shared.api.TravelTogetherInviteResponseDto
import io.tripventory.shared.api.TravelTogetherShareDto
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.autopilot.ActiveFlightGeoWindow
import io.tripventory.shared.autopilot.AirportGeoRef
import io.tripventory.shared.autopilot.AutopilotActivityLabel
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotProfile
import io.tripventory.shared.autopilot.AutopilotRecordsSummary
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.ConfirmedDiscoveryFact
import io.tripventory.shared.autopilot.DailyRecap
import io.tripventory.shared.autopilot.FactProvenance
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.FlightSplitPolicy
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.InstalledPackRecord
import io.tripventory.shared.autopilot.LiveTripScoreSummary
import io.tripventory.shared.autopilot.LiveTripScoringEngine
import io.tripventory.shared.autopilot.LocalGeoContextResolver
import io.tripventory.shared.autopilot.OfflineRegionPackManager
import io.tripventory.shared.autopilot.OfflineRegionPackManifest
import io.tripventory.shared.autopilot.PlaceGeoRef
import io.tripventory.shared.autopilot.PlannedFlightWindow
import io.tripventory.shared.autopilot.RadarCandidate
import io.tripventory.shared.autopilot.RadarFilter
import io.tripventory.shared.autopilot.RegionalCoverageReport
import io.tripventory.shared.autopilot.SmartFlightSplitEngine
import io.tripventory.shared.autopilot.TrackCleanupAndEditEngine
import io.tripventory.shared.autopilot.TrackEditHistory
import io.tripventory.shared.autopilot.TrackEditSnapshot
import io.tripventory.shared.autopilot.TravelRadarEngine
import io.tripventory.shared.autopilot.TripRecapAndCoverageEngine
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
    private val editEngine = TrackCleanupAndEditEngine()
    private var editHistory = TrackEditHistory()
    private var detailRevision = 0L

    private fun selectTripForDisplay(trip: RoadTripDto?) {
        detailRevision++
        if (trip?.id != selectedTrip?.id) {
            editHistory = TrackEditHistory()
            canUndoEdit = false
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
    var canUndoEdit by mutableStateOf(false)
        private set

    val isRecordingActive: Boolean
        get() = captureSession?.running == true

    val isPaused: Boolean
        get() = captureSession?.intent == io.tripventory.shared.autopilot.AutopilotIntent.PAUSED

    val isWaitingForFix: Boolean
        get() = captureSession?.waitingForFix == true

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
        recomputeDerivedPanels()
    }

    private suspend fun loadOfflineCatalogues() {
        runCatching {
            val airports = airportCatalogue.all()
            cachedAirportRefs = airports.mapNotNull { a ->
                val lat = a.latitude
                val lon = a.longitude
                if (lat != null && lon != null) AirportGeoRef(a.iataCode, lat, lon) else null
            }
        }
        runCatching {
            val places = placeCatalogue.all()
            cachedAllPlaces = places
            cachedPlacesById = places.associateBy { it.geoEntityId }
            cachedPlaceRefs = places.mapNotNull { p ->
                val lat = p.latitude
                val lon = p.longitude
                if (lat != null && lon != null) {
                    PlaceGeoRef(p.geoEntityId, lat, lon, p.categoryCode?.contains("PARK", ignoreCase = true) == true)
                } else null
            }
        }
        runCatching {
            val flights = flightApi.myFlights()
            val byIata = cachedAirportRefs.associateBy { it.iata }
            cachedPlannedFlights = flights.mapNotNull { f ->
                val depMs = parseInstantMs(f.actualDeparture?.instantUtc ?: f.flight.scheduledDeparture.instantUtc) ?: return@mapNotNull null
                val arrMs = parseInstantMs(f.actualArrival?.instantUtc ?: f.flight.scheduledArrival.instantUtc) ?: return@mapNotNull null
                val dep = byIata[f.flight.originIata]
                val arr = byIata[f.actualDestinationIata ?: f.flight.destinationIata]
                PlannedFlightWindow(
                    segmentId = f.id,
                    departureIata = f.flight.originIata,
                    departureLat = dep?.latitude ?: 0.0,
                    departureLon = dep?.longitude ?: 0.0,
                    arrivalIata = f.actualDestinationIata ?: f.flight.destinationIata,
                    arrivalLat = arr?.latitude ?: 0.0,
                    arrivalLon = arr?.longitude ?: 0.0,
                    scheduledDepartureMs = depMs,
                    scheduledArrivalMs = arrMs,
                    status = f.status
                )
            }
            cachedFlightWindows = cachedPlannedFlights.filterNot {
                it.status in setOf("CANCELLED", "DIVERTED", "UNCONFIRMED")
            }.map {
                ActiveFlightGeoWindow(it.segmentId, it.scheduledDepartureMs, it.scheduledArrivalMs, it.departureIata, it.arrivalIata)
            }
        }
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
        consents = matrix.copy(consentedAtMs = clockMs(), revokedAtMs = null)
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
                    if (splitPending) return@launch
                    val pending = session.trip ?: session.listLocalTrips().firstOrNull {
                        localStorage.getStringOrNull(splitKey(it.id)) != null
                    }
                    if (pending != null && localStorage.getStringOrNull(splitKey(pending.id)) != null) {
                        session.restore(pending)
                        if (retrySplit(pending.id)) return@launch
                    }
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
        if (splitPending || session.trip?.id?.let { retrySplit(it) } == true) return
        scope.launch {
            busy = true; lastError = null
            try {
                session.finish(roadTripApi)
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
        if (isManual || (fact.visitId == null && fact.suggestionId == null)) {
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

    fun splitSegment(segmentId: String) {
        val current = effectiveSegments()
        val target = current.firstOrNull { it.id == segmentId } ?: return
        val splitMs = target.startEpochMillis + target.durationMillis / 2L
        val splitSeq = target.startSequenceNo + ((target.endSequenceNo - target.startSequenceNo) / 2L)
        editHistory.push(TrackEditSnapshot(current, activeTripTitle, clockMs()))
        val (updated, _) = editEngine.splitSegment(current, segmentId, splitMs, splitSeq)
        applySegmentUpdate(updated)
    }

    fun mergePrevious(segmentId: String) {
        val current = effectiveSegments()
        val idx = current.indexOfFirst { it.id == segmentId }
        if (idx <= 0) return
        val prev = current[idx - 1]
        editHistory.push(TrackEditSnapshot(current, activeTripTitle, clockMs()))
        val (updated, _) = editEngine.mergeAdjacent(current, prev.id, segmentId)
        applySegmentUpdate(updated)
    }

    fun toggleSegmentPrivate(segmentId: String) {
        val current = effectiveSegments()
        val target = current.firstOrNull { it.id == segmentId } ?: return
        editHistory.push(TrackEditSnapshot(current, activeTripTitle, clockMs()))
        val updated = editEngine.updateSegment(current, segmentId, isPrivate = !target.isPrivate)
        applySegmentUpdate(updated)
    }

    fun undoLastEdit() {
        val current = effectiveSegments()
        val prev = editHistory.undo(TrackEditSnapshot(current, activeTripTitle, clockMs())) ?: return
        // This history restores segment edits, not trip topology. applySegmentUpdate syncs
        // the restored segments; a separate backend topology undo could move privacy ranges
        // to an unrelated trip and must never be invoked implicitly.
        applySegmentUpdate(prev.segments, pushHistory = false)
    }

    private fun applySegmentUpdate(updated: List<AutopilotSegment>, pushHistory: Boolean = true) {
        val tripId = selectedTrip?.id ?: captureSession?.trip?.id ?: return
        if (updated.any { it.tripId != tripId }) return
        detailRevision++
        segments = updated
        val session = captureSession
        if (session?.trip?.id == tripId) {
            session.replaceLiveSegments(updated)
        } else if (session?.localTrackStore?.getManifest(tripId) != null) {
            session.localTrackStore.saveSegments(tripId, updated)
        }
        canUndoEdit = editHistory.canUndo
        if (!prefs.onDeviceOnly && prefs.cloudTrackSync && consents.cloudTrackSync && session?.isTripLocalOnly(tripId) != true) {
            scope.launch {
                runCatching { autopilotApi.upsertSegments(tripId, updated.map { it.toDto() }) }
                    .onFailure { if (it is CancellationException) throw it; lastError = it.message }
            }
        }
        scope.launch { recomputeDerivedPanels() }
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
        if (!session.running || sample.sessionId != tripId || splitPending) return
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
        if (!consents.landingDetection || !session.running || splitPending || (latestSample != null && latestSample.sessionId != tripId)) return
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
        promptTripId = captureSession?.trip?.id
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

    private var splitPending = false
    private var promptTripId: String? = null
    private val splitJson = kotlinx.serialization.json.Json
    private fun splitKey(id: String) = "autopilot.flightSplit.$accountNamespace.$id"

    private fun retrySplit(tripId: String): Boolean {
        val raw = localStorage.getStringOrNull(splitKey(tripId)) ?: return false
        val request = runCatching { splitJson.decodeFromString(FlightSplitRequestDto.serializer(), raw) }
            .getOrElse { lastError = it.message; return true }
        runSplit(tripId, request)
        return true
    }

    fun executeFlightSplit(
        flightSegmentId: String,
        finishAtMs: Long,
        startNext: Boolean,
        nextTripStartAtMs: Long? = null
    ) {
        val tripId = captureSession?.trip?.id ?: return
        if (promptTripId != null && promptTripId != tripId) return
        if (splitPending || retrySplit(tripId)) return
        val landing = nextTripStartAtMs?.takeIf { startNext && it >= finishAtMs && it <= clockMs() }
        if (finishAtMs > clockMs() || (startNext && landing == null)) return
        runSplit(tripId, FlightSplitRequestDto(
            flightSegmentId = flightSegmentId,
            finishAtEpochMillis = finishAtMs,
            startNextTrip = landing != null,
            nextTripStartEpochMillis = landing,
            nextTripTitle = cachedPlannedFlights.singleOrNull { it.segmentId == flightSegmentId }?.arrivalIata,
            clientMutationId = flightCoordinator.deterministicKey(tripId, flightSegmentId, finishAtMs)
        ))
    }

    private fun runSplit(tripId: String, request: FlightSplitRequestDto) {
        val session = captureSession ?: return
        if (splitPending || session.trip?.id != tripId || !consents.exactTrackRecording || incognitoPreset != null) return
        splitPending = true
        scope.launch {
            busy = true
            try {
                kotlinx.coroutines.yield()
                check(session.trip?.id == tripId && consents.exactTrackRecording && incognitoPreset == null)
                val key = splitKey(tripId)
                val encoded = splitJson.encodeToString(FlightSplitRequestDto.serializer(), request)
                localStorage.putString(key, encoded)
                when (localStorage.awaitPersistenceFor(setOf(key))) {
                    false -> error("Flight split persistence failed")
                    null -> localStorage.awaitPersistence()
                    true -> Unit
                }
                check(localStorage.getPrimaryStringOrNull(key) == encoded)
                check(consents.exactTrackRecording && incognitoPreset == null && session.trip?.id == tripId)
                var next: RoadTripDto? = null
                var applied = false
                val handoff = mutableListOf<io.tripventory.compose.DeviceLocationSample?>()
                val landingMs = request.nextTripStartEpochMillis
                val sink: ((io.tripventory.compose.DeviceLocationSample?) -> Unit)? = if (landingMs == null) null else { fix ->
                    if (consents.exactTrackRecording && incognitoPreset == null &&
                        (fix == null || (parseInstantMs(fix.recordedAt) ?: Long.MIN_VALUE) >= landingMs)) {
                        handoff.add(fix)
                    }
                }
                session.finish(roadTripApi, FinishReason.FLIGHT_SPLIT, request.finishAtEpochMillis, tripId, sink) { local ->
                    check(consents.exactTrackRecording && incognitoPreset == null)
                    request.nextTripStartEpochMillis?.let { session.localTrackStore.checkLandingBoundary(tripId, it) }
                    val nextId = if (local) {
                        if (request.startNextTrip) "$tripId:after:${request.flightSegmentId}" else null
                    } else {
                        check(consents.cloudTrackSync && prefs.cloudTrackSync && !prefs.onDeviceOnly)
                        val response = autopilotApi.flightSplit(tripId, request)
                        check(response.finishedTripId == tripId && response.linkedFlightSegmentId == request.flightSegmentId &&
                            response.operationId == request.clientMutationId)
                        response.nextTripId
                    }
                    check(request.startNextTrip == (nextId != null))
                    if (nextId != null) {
                        val start = checkNotNull(request.nextTripStartEpochMillis)
                        val created = localOnlyTripDto(start).copy(id = nextId, title = request.nextTripTitle ?: "Next leg")
                        check(consents.exactTrackRecording && incognitoPreset == null && session.trip?.id == tripId)
                        session.localTrackStore.moveLandingFixes(tripId, created, start, local, request.clientMutationId, clockMs())
                        next = created
                    }
                    applied = true
                }
                check(applied && session.trip == null)
                flightCoordinator.markExecuted(request.clientMutationId)
                flightSplitPrompt = null
                localStorage.remove(key)
                val created = next
                if (created != null && consents.exactTrackRecording && incognitoPreset == null) {
                    if (selectedTrip == null || selectedTrip?.id == tripId) selectTripForDisplay(created)
                    session.restore(created)
                    session.begin(languageTagProvider(), stringsProvider())
                    if (!session.running) lastError = session.message
                    else session.replayLandingFixes(created.id, handoff, stringsProvider())
                }
                trips = mergeLocalAndRemoteTrips(trips.filterNot { it.id == tripId || it.id == created?.id })
                if (created == null && selectedTrip?.id == tripId) {
                    val finished = trips.firstOrNull { it.id == tripId }
                    selectTripForDisplay(finished)
                    if (finished != null) {
                        val track = session.loadLocalTrack(tripId)
                        samples = track.first
                        segments = track.second
                    }
                }
                recomputeDerivedPanels()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message ?: e::class.simpleName
            } finally {
                busy = false
                splitPending = false
            }
        }
    }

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
            refreshRecordingResolver()
            captureSession?.listLocalTrips()?.forEach { localStorage.remove(splitKey(it.id)) }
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

    private var candidateCatalogue: List<io.tripventory.shared.api.PlaceSnapshotEntryDto>? = null
    private var candidateSeen = emptySet<String>()
    private var candidateWants = emptySet<String>()
    private var cachedCandidates = emptyList<RadarCandidate>()

    private suspend fun recomputeDerivedPanels() {
        if (cachedAllPlaces.isEmpty()) {
            val loaded = runCatching { placeCatalogue.all() }.getOrDefault(emptyList())
            if (loaded.isNotEmpty()) { cachedAllPlaces = loaded; cachedPlacesById = loaded.associateBy { it.geoEntityId } }
        }
        val explore = exploreStore.snapshot.value.state
        val activeWantIds = explore.wantEpisodesByPlace.filterValues { eps -> eps.any { it.isOpen } }.keys
        val curSamples = effectiveSamples(); val curSegs = effectiveSegments()
        val anchor = curSamples.lastOrNull { sample ->
            privacyZones.none { it.contains(sample.latitude, sample.longitude) } &&
                curSegs.none { it.isPrivate && (sample.sequenceNo in it.startSequenceNo..it.endSequenceNo ||
                    sample.epochMillis in it.startEpochMillis..it.endEpochMillis) }
        }
        val arrivals = autoVisitEngine?.snapshot?.value?.arrivals.orEmpty()
        val suggestions = autoVisitEngine?.snapshot?.value?.suggestions.orEmpty()
        val lifetimeSeenIds = explore.footprintBeenIds + arrivals.map { it.placeId }
        if (candidateCatalogue !== cachedAllPlaces || candidateSeen != lifetimeSeenIds || candidateWants != activeWantIds) {
            cachedCandidates = cachedAllPlaces.mapNotNull { p ->
                val lat = p.latitude ?: return@mapNotNull null
                val lon = p.longitude ?: return@mapNotNull null
                RadarCandidate(p.geoEntityId, p.name, lat, lon, p.categoryCode ?: p.entityType,
                    p.explore?.publishedScore?.score?.totalTenThousandths?.div(10_000.0),
                    p.geoEntityId in lifetimeSeenIds, p.geoEntityId in activeWantIds)
            }
            candidateCatalogue = cachedAllPlaces
            candidateSeen = lifetimeSeenIds
            candidateWants = activeWantIds.toSet()
        }
        val candidates = cachedCandidates
        nearbyCandidates = if (anchor != null) {
            radarEngine.filter(candidates, anchor.latitude, anchor.longitude, captureSession?.currentMode ?: AutopilotMode.CAR, clockMs(), RadarFilter(maxDistanceKm = 120.0)).map { it.first }.take(40)
        } else candidates.sortedByDescending { it.score ?: -1.0 }.take(20)
        val packCountries = installedPacks.flatMap { rec -> packManager.readInstalledPayload(rec.manifest.packId)?.countryCodes.orEmpty() }.toSet()
        val projected = discoveryProjector.project(selectedTrip ?: captureSession?.trip, curSegs, cachedPlacesById, explore, arrivals, suggestions, suppressedIds, candidates, packCountries, trips)
        discoveries = projected.discoveries; bestDiscovery = projected.bestDiscovery
        pendingUndoRetryIds = discoveryProjector.pendingUndoRetries()
        scoreSummary = scoringEngine.scoreTrip(projected.discoveries)
        records = scoringEngine.computeRecords(curSegs, projected.discoveries)
        dailyRecaps = recapEngine.buildDays(curSegs, projected.discoveries, curSamples)
        coverageReport = projected.coverageReport
    }
}
