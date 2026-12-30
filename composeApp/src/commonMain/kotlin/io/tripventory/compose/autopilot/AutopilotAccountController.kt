package io.tripventory.compose.autopilot

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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

val LocalAutopilotController = compositionLocalOf<AutopilotAccountController?> { null }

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
    private val editHistory = TrackEditHistory()
    private val flightSplitEngine = SmartFlightSplitEngine()
    val packManager = OfflineRegionPackManager(localStorage, accountNamespace)
    private val localPrefsStore = AutopilotLocalPreferencesStore(localStorage, accountNamespace)
    private var initialLoadDone = false
    internal var lastStartJob: kotlinx.coroutines.Job? = null

    private var cachedAirportRefs: List<AirportGeoRef> = emptyList()
    private var cachedPlaceRefs: List<PlaceGeoRef> = emptyList()
    private var cachedFlightWindows: List<ActiveFlightGeoWindow> = emptyList()
    private var cachedPlannedFlights: List<PlannedFlightWindow> = emptyList()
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
        if (initialLoadDone) return
        initialLoadDone = true
        loadInitial()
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
            cachedFlightWindows = cachedPlannedFlights.map {
                ActiveFlightGeoWindow(it.segmentId, it.scheduledDepartureMs, it.scheduledArrivalMs, it.departureIata, it.arrivalIata)
            }
        }
        resolver = packManager.mergeIntoResolver(cachedAirportRefs, cachedPlaceRefs, cachedFlightWindows)
    }

    suspend fun loadTripDetails(trip: RoadTripDto) {
        selectedTrip = trip
        samples = emptyList()
        segments = emptyList()
        val local = captureSession?.loadLocalTrack(trip.id)
        if (local != null && (local.first.isNotEmpty() || local.second.isNotEmpty())) {
            samples = local.first
            segments = local.second
        }
        if (samples.isEmpty()) {
            runCatching {
                val detail = roadTripApi.get(trip.id)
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
                            headingDeg = pt.headingDegrees
                        )
                    }
                }
            }.onFailure { if (it is CancellationException) throw it }
        }
        runCatching {
            val remoteSegs = autopilotApi.listSegments(trip.id)
            if (remoteSegs.isNotEmpty()) {
                segments = remoteSegs.map { it.toDomainSegment() }
            }
        }.onFailure { if (it is CancellationException) throw it }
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
                    val created = session.trip ?: if (!targetPrefs.onDeviceOnly && targetPrefs.cloudTrackSync) {
                        runCatching { roadTripApi.startRecording(StartRoadTripRecordingRequestDto(travelMode = "CAR")) }
                            .getOrElse { localOnlyTripDto(clockMs()) }
                    } else {
                        localOnlyTripDto(clockMs())
                    }
                    selectedTrip = created
                    session.localTrackStore.ensureTripRegistered(created, targetPrefs.onDeviceOnly || !targetPrefs.cloudTrackSync, clockMs())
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
    }

    fun removePrivacyZone(zoneId: String) {
        val updated = privacyZones.filterNot { it.id == zoneId }
        privacyZones = updated
        localPrefsStore.savePrivacyZones(updated)
        captureSession?.setPrivacyZones(updated)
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
        scope.launch {
            busy = true
            lastError = null
            try {
                session.finish(roadTripApi)
                val remoteTrips = runCatching { roadTripApi.list() }.getOrDefault(emptyList())
                trips = mergeLocalAndRemoteTrips(remoteTrips)
                cockpitOpen = false
                recomputeDerivedPanels()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message
            } finally {
                busy = false
            }
        }
    }

    fun openCockpit() {
        cockpitOpen = true
        scope.launch {
            ensureLoaded()
            if (trips.isEmpty()) {
                val remote = runCatching { roadTripApi.list() }.getOrDefault(emptyList())
                trips = mergeLocalAndRemoteTrips(remote)
            }
            val active = selectedTrip ?: trips.firstOrNull()
            if (active != null) loadTripDetails(active)
            else recomputeDerivedPanels()
        }
    }

    fun closeCockpit() {
        cockpitOpen = false
    }

    fun openTrip(trip: RoadTripDto) {
        scope.launch {
            loadTripDetails(trip)
            cockpitOpen = true
        }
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

    fun undoDiscovery(geoEntityId: String) {
        scope.launch {
            runCatching {
                // Only soft-delete visits explicitly traced to an automatic arrival; never touch manual visits!
                val arrivalVisitId = autoVisitEngine?.snapshot?.value?.arrivals
                    ?.firstOrNull { it.placeId == geoEntityId }?.visitId
                if (arrivalVisitId != null) {
                    travelDataApi.deleteVisit(arrivalVisitId)
                    exploreStore.refresh()
                }
                autoVisitEngine?.let { engine ->
                    engine.snapshot.value.suggestions.firstOrNull { it.placeId == geoEntityId }?.let {
                        engine.dismissSuggestion(it.id)
                    }
                }
                suppressedIds = suppressedIds + geoEntityId
                discoveries = discoveries.filterNot { it.geoEntityId == geoEntityId }
                recomputeDerivedPanels()
            }.onFailure { if (it is CancellationException) throw it; lastError = it.message }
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
        applySegmentUpdate(prev.segments, pushHistory = false)
        selectedTrip?.id?.let { tripId ->
            scope.launch {
                runCatching { autopilotApi.undoLastOp(tripId) }
                    .onFailure { if (it is CancellationException) throw it }
            }
        }
    }

    private fun applySegmentUpdate(updated: List<AutopilotSegment>, pushHistory: Boolean = true) {
        segments = updated
        captureSession?.replaceLiveSegments(updated)
        canUndoEdit = editHistory.canUndo
        val tripId = selectedTrip?.id
        if (tripId != null && !prefs.onDeviceOnly && prefs.cloudTrackSync && captureSession?.isTripLocalOnly(tripId) != true) {
            scope.launch {
                runCatching { autopilotApi.upsertSegments(tripId, updated.map { it.toDto() }) }
                    .onFailure { if (it is CancellationException) throw it; lastError = it.message }
            }
        }
        scope.launch { recomputeDerivedPanels() }
    }

    fun evaluateFlights(departureEvidenceAtMs: Long? = null, landingFixAtMs: Long? = null) {
        val tripId = selectedTrip?.id ?: captureSession?.trip?.id ?: return
        val policy = runCatching { FlightSplitPolicy.valueOf(prefs.flightSplitPolicy) }.getOrDefault(FlightSplitPolicy.ASK_WHEN_AMBIGUOUS)
        val matched = cachedPlannedFlights.firstOrNull { flight ->
            val t = effectiveSamples().lastOrNull()?.epochMillis ?: clockMs()
            t in (flight.scheduledDepartureMs - 3_600_000L)..(flight.scheduledArrivalMs + 7_200_000L)
        }
        val outcome = flightSplitEngine.evaluateSplit(
            activeTripId = tripId,
            policy = policy,
            autoFinishEnabled = prefs.autoFinishOnFlight,
            autoStartNextTripEnabled = prefs.autoStartAfterFlight,
            flight = matched,
            gpsLostInTerminal = false,
            airplaneModeOnly = false,
            terminalDwellOnly = false,
            departureEvidenceAtMs = departureEvidenceAtMs,
            landingFixAtMs = landingFixAtMs
        )
        flightSplitPrompt = if (outcome is FlightSplitOutcome.NoSplit) null else outcome
    }

    fun executeFlightSplit(flightSegmentId: String, finishAtMs: Long, startNext: Boolean) {
        val tripId = selectedTrip?.id ?: captureSession?.trip?.id ?: return
        scope.launch {
            busy = true
            try {
                autopilotApi.flightSplit(
                    tripId,
                    FlightSplitRequestDto(
                        flightSegmentId = flightSegmentId,
                        finishAtEpochMillis = finishAtMs,
                        startNextTrip = startNext,
                        nextTripStartEpochMillis = if (startNext) finishAtMs + 60_000L else null,
                        clientMutationId = outbox.newClientMutationId()
                    )
                )
                flightSplitPrompt = null
                trips = roadTripApi.list()
                recomputeDerivedPanels()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.message
            } finally {
                busy = false
            }
        }
    }

    fun updatePreferences(updated: AutopilotPreferencesDto) {
        val prev = prefs
        val normalized = if (updated.onDeviceOnly) updated.copy(cloudTrackSync = false) else updated
        prefs = normalized
        consents = consents.copy(
            cloudTrackSync = normalized.cloudTrackSync && !normalized.onDeviceOnly,
            smartAlerts = normalized.smartAlerts
        )
        scope.launch {
            try {
                if (normalized.onDeviceOnly) {
                    captureSession?.enforceOnDeviceOnlyPurge()
                }
                prefs = autopilotApi.updatePreferences(normalized)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                prefs = prev
                lastError = e.message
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
            captureSession?.enforceOnDeviceOnlyPurge()
            runCatching { autoVisitEngine?.revoke() }
            consents = AutopilotConsentMatrix(revokedAtMs = clockMs())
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

    fun installOfflinePack(packId: String, freeStorageBytes: Long = 200_000_000L) {
        val result = packManager.installBundledPack(packId, freeStorageBytes, clockMs())
        installedPacks = packManager.installedPacks()
        availablePacks = packManager.availablePacks()
        resolver = packManager.mergeIntoResolver(cachedAirportRefs, cachedPlaceRefs, cachedFlightWindows)
        if (result.state != io.tripventory.shared.autopilot.PackInstallState.INSTALLED) {
            lastError = "Offline pack install status: ${result.state.name}"
        }
    }

    fun rollbackOfflinePack(packId: String) {
        packManager.rollback(packId)
        installedPacks = packManager.installedPacks()
        resolver = packManager.mergeIntoResolver(cachedAirportRefs, cachedPlaceRefs, cachedFlightWindows)
    }

    fun removeOfflinePack(packId: String) {
        packManager.remove(packId)
        installedPacks = packManager.installedPacks()
        resolver = packManager.mergeIntoResolver(cachedAirportRefs, cachedPlaceRefs, cachedFlightWindows)
    }

    fun exportMedia(aspectRatio: String, durationSeconds: Int, style: String, onDone: (Result<String>) -> Unit = {}) {
        // R01 invariant: NEVER pre-filter isPrivate segments before AutopilotPublicProjection!
        val segs = effectiveSegments()
        val tripId = selectedTrip?.id ?: captureSession?.trip?.id
        val samps = tripId?.let { captureSession?.loadAllDurableSamples(it) }?.takeIf { it.isNotEmpty() }
            ?: effectiveSamples()
        val disc = discoveries
        val zones = privacyZones
        val title = activeTripTitle.ifBlank { "Tripventory" }
        scope.launch {
            val result = runCatching {
                AutopilotMediaExporter.export(
                    title = title,
                    segments = segs,
                    samples = samps,
                    discoveries = disc,
                    aspectRatio = aspectRatio,
                    durationSeconds = durationSeconds,
                    style = style,
                    privacyZones = zones
                )
            }
            result.onSuccess { statusNotice = it }.onFailure { lastError = it.message }
            onDone(result)
        }
    }

    fun cancelExport() {
        AutopilotMediaExporter.cancel()
    }

    private suspend fun recomputeDerivedPanels() {
        val explore = exploreStore.snapshot.value.state
        val activeWantIds = explore.wantEpisodesByPlace.filterValues { eps -> eps.any { it.isOpen } }.keys
        val allPlaces = runCatching { placeCatalogue.all() }.getOrDefault(emptyList())
        val curSamples = effectiveSamples()
        val curSegs = effectiveSegments()
        val anchor = curSamples.lastOrNull()
        val seenPlaceIds = explore.footprintBeenIds + (autoVisitEngine?.snapshot?.value?.arrivals?.map { it.placeId } ?: emptyList())

        val candidates = allPlaces.mapNotNull { p ->
            val lat = p.latitude ?: return@mapNotNull null
            val lon = p.longitude ?: return@mapNotNull null
            val realScore = p.explore?.publishedScore?.score?.totalTenThousandths?.div(1000.0)
            RadarCandidate(
                geoEntityId = p.geoEntityId,
                name = p.name,
                latitude = lat,
                longitude = lon,
                categoryCode = p.categoryCode ?: p.entityType,
                score = realScore,
                visited = p.geoEntityId in seenPlaceIds,
                wanted = p.geoEntityId in activeWantIds
            )
        }
        nearbyCandidates = if (anchor != null) {
            radarEngine.filter(
                candidates = candidates,
                hereLat = anchor.latitude,
                hereLon = anchor.longitude,
                mode = captureSession?.currentMode ?: AutopilotMode.CAR,
                nowMs = clockMs(),
                filter = RadarFilter(maxDistanceKm = 120.0)
            ).map { it.first }.take(40)
        } else {
            candidates.sortedByDescending { it.score ?: -1.0 }.take(20)
        }

        val confirmed = allPlaces
            .filter { it.geoEntityId in seenPlaceIds && it.geoEntityId !in suppressedIds }
            .map { p ->
                val realScore = p.explore?.publishedScore?.score?.totalTenThousandths?.div(1000.0)
                ConfirmedDiscoveryFact(
                    geoEntityId = p.geoEntityId,
                    name = p.name,
                    categoryCode = p.categoryCode ?: p.entityType,
                    countryCode = p.countryIso3 ?: "UNK",
                    score = realScore,
                    confirmed = true,
                    isFirstVisit = true,
                    latitude = p.latitude ?: 0.0,
                    longitude = p.longitude ?: 0.0,
                    isAirportOnly = false
                )
            }
        discoveries = confirmed
        scoreSummary = scoringEngine.scoreTrip(confirmed)
        records = scoringEngine.computeRecords(curSegs, confirmed)
        dailyRecaps = curSegs
            .map { it.startLocalDate }
            .distinct()
            .sorted()
            .map { day -> recapEngine.buildDailyRecap(day, curSegs, confirmed) }
        coverageReport = if (candidates.isNotEmpty()) {
            recapEngine.buildCoverage(
                regionLabel = "Catalogue",
                qualifiedCandidates = candidates,
                denominatorReliable = true,
                sourceLabel = "Tripventory catalogue",
                datasetVersion = "v1",
                criteriaLabel = "Active catalogued places"
            )
        } else null
    }
}

/** Remember an account-scoped [AutopilotAccountController] without bloating App.kt. */
@Composable
fun rememberAutopilotController(
    accountNamespace: String,
    scope: CoroutineScope,
    roadTripApi: RoadTripApi,
    flightApi: FlightApi,
    travelDataApi: TravelDataApi,
    exploreStore: ExploreStateStore,
    placeCatalogue: PlaceOfflineCatalogue,
    airportCatalogue: AirportOfflineCatalogue,
    outbox: OfflineOutbox,
    localStorage: OfflineCacheStorage,
    autoVisitEngine: AutoVisitEngine?,
    rawLocationRecorder: DeviceLocationRecorder?,
    accessTokens: io.tripventory.compose.AccessTokenProvider?,
    languageTagProvider: () -> String,
    stringsProvider: () -> UiStrings,
    flushQueue: suspend () -> Unit,
): AutopilotAccountController {
    val api = remember(accountNamespace, accessTokens) {
        KtorAutopilotApi.create(accessTokens, languageTagProvider())
    }
    val controller = remember(accountNamespace, roadTripApi, flightApi, travelDataApi, exploreStore, autoVisitEngine, rawLocationRecorder) {
        AutopilotAccountController(
            accountNamespace = accountNamespace,
            scope = scope,
            autopilotApi = api,
            roadTripApi = roadTripApi,
            flightApi = flightApi,
            travelDataApi = travelDataApi,
            exploreStore = exploreStore,
            placeCatalogue = placeCatalogue,
            airportCatalogue = airportCatalogue,
            outbox = outbox,
            localStorage = localStorage,
            autoVisitEngine = autoVisitEngine,
            rawLocationRecorder = rawLocationRecorder,
            isWebPlatform = AutoVisitRuntime.foregroundSource == null,
            languageTagProvider = languageTagProvider,
            stringsProvider = stringsProvider,
            flushQueue = flushQueue
        )
    }
    DisposableEffect(controller) {
        onDispose { controller.captureSession?.clear() }
    }
    return controller
}

/** Root-level full-screen cockpit overlay mounted cleanly from App.kt. */
@Composable
fun AutopilotRootOverlay(strings: UiStrings) {
    val controller = LocalAutopilotController.current ?: return
    if (!controller.cockpitOpen) return
    LiveTripScreen(
        strings = strings,
        controller = controller,
        onBack = controller::closeCockpit
    )
}
