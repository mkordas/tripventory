package io.tripventory.compose.autopilot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.UiStrings
import io.tripventory.shared.api.AutopilotPreferencesDto
import io.tripventory.shared.api.FlightSplitRequestDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.autopilot.AutopilotConsentMatrix
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.FlightSplitOutcome
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.PlannedFlightWindow
import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * Durable, crash-safe Smart Flight Split handoff runner (v4 §3 / N01 / N02 / G04).
 *
 * Replaces RAM-only `handoff` buffers with [AutopilotFlightHandoffStore] so a process kill at
 * any phase (`PENDING_SEND`, `REMOTE_COMMITTED`, `LOCAL_MOVED`, `RESUMING`) automatically recovers
 * on next cold start with exact `clientSampleId` sets and zero duplicate trips or flights.
 */
internal class AutopilotFlightSplitRunner(
    private val accountNamespace: String,
    private val scope: CoroutineScope,
    private val localStorage: OfflineCacheStorage,
    private val autopilotApi: AutopilotApi,
    private val roadTripApi: io.tripventory.compose.RoadTripApi,
    private val flightCoordinator: AutopilotFlightCoordinator,
    private val captureSession: AutopilotCaptureSession?,
    private val isWebPlatform: Boolean,
    private val consentsProvider: () -> AutopilotConsentMatrix,
    private val prefsProvider: () -> AutopilotPreferencesDto,
    private val incognitoProvider: () -> IncognitoPreset?,
    private val plannedFlightsProvider: () -> List<PlannedFlightWindow>,
    private val selectedTripIdProvider: () -> String?,
    private val languageTagProvider: () -> String,
    private val stringsProvider: () -> UiStrings,
    private val clockMs: () -> Long,
    private val onSelectTrip: (RoadTripDto?) -> Unit,
    private val onRefreshTrips: (excludeIds: Set<String>) -> Unit,
    private val onSetTrackView: (List<AutopilotSample>, List<AutopilotSegment>) -> Unit,
    private val onBusyChanged: (Boolean) -> Unit,
    private val onError: (String?) -> Unit,
    private val onRecomputePanels: suspend () -> Unit,
    private val onPromptCleared: () -> Unit
) {
    val handoffStore = AutopilotFlightHandoffStore(localStorage, accountNamespace)
    private val splitJson = Json { ignoreUnknownKeys = true }
    private val sinkMutex = Mutex()
    private val runMutex = Mutex()

    @kotlin.concurrent.Volatile var splitPending: Boolean = false
        private set
    var promptTripId: String? = null
    var lastStartedNextLegTitle by mutableStateOf<String?>(null)
        private set
    var lastSplitJob: Job? = null
        internal set

    fun legacySplitKey(tripId: String): String = "autopilot.flightSplit.$accountNamespace.$tripId"

    fun clearLegacyKey(tripId: String) {
        localStorage.remove(legacySplitKey(tripId))
    }

    suspend fun clearAllForAccount() {
        captureSession?.listLocalTrips()?.forEach { localStorage.remove(legacySplitKey(it.id)) }
        handoffStore.clearAllForAccount()
        lastStartedNextLegTitle = null
        promptTripId = null
    }

    fun executeFlightSplit(
        flightSegmentId: String,
        finishAtMs: Long,
        startNext: Boolean,
        nextTripStartAtMs: Long? = null
    ) {
        val tripId = captureSession?.trip?.id ?: return
        if (promptTripId != null && promptTripId != tripId) return
        if (splitPending || retrySplitIfPending(tripId)) return
        val landing = nextTripStartAtMs?.takeIf { startNext && it >= finishAtMs && it <= clockMs() }
        if (finishAtMs > clockMs() || (startNext && landing == null)) return
        val req = FlightSplitRequestDto(
            flightSegmentId = flightSegmentId,
            finishAtEpochMillis = finishAtMs,
            startNextTrip = landing != null,
            nextTripStartEpochMillis = landing,
            nextTripTitle = plannedFlightsProvider().singleOrNull { it.segmentId == flightSegmentId }?.arrivalIata,
            clientMutationId = flightCoordinator.deterministicKey(tripId, flightSegmentId, finishAtMs)
        )
        runSplit(tripId, req)
    }

    fun retrySplitIfPending(tripId: String): Boolean {
        val durable = handoffStore.load(tripId)
        if (durable != null) {
            runSplit(tripId, durable.request)
            return true
        }
        val raw = localStorage.getStringOrNull(legacySplitKey(tripId)) ?: return false
        val request = runCatching { splitJson.decodeFromString(FlightSplitRequestDto.serializer(), raw) }
            .getOrElse { onError(it.message); return true }
        runSplit(tripId, request)
        return true
    }

    /** Automatically recovers any pending durable flight handoff on cold start without tapping Start. */
    suspend fun recoverPendingHandoffs(): Boolean {
        if (isWebPlatform) return false
        val session = captureSession ?: return false
        if (!consentsProvider().exactTrackRecording || incognitoProvider() != null) return false
        if (splitPending) return true

        val pendingDurable = handoffStore.pendingForAccount().firstOrNull()
        if (pendingDurable != null) {
            if (session.trip == null && pendingDurable.phase != FlightHandoffPhase.LOCAL_MOVED && pendingDurable.phase != FlightHandoffPhase.RESUMING) {
                session.localTrackStore.getManifest(pendingDurable.sourceTripId)?.let { m ->
                    session.restore(
                        RoadTripDto(
                            id = m.tripId, activityId = m.activityId, title = m.title,
                            captureMode = "GPS_RECORDING", status = "RECORDING",
                            startedAt = m.startedAt, rowVersion = 1L, createdAt = m.startedAt ?: "",
                            trackPointCount = m.sampleCount, lastSequenceNo = m.lastSequenceNo.takeIf { it >= 0L }
                        )
                    )
                }
            }
            executeDurableHandoff(pendingDurable.sourceTripId, pendingDurable.request)
            return true
        }

        val legacyTrip = session.trip ?: session.listLocalTrips().firstOrNull {
            localStorage.getStringOrNull(legacySplitKey(it.id)) != null
        } ?: return false
        val raw = localStorage.getStringOrNull(legacySplitKey(legacyTrip.id)) ?: return false
        val req = runCatching { splitJson.decodeFromString(FlightSplitRequestDto.serializer(), raw) }.getOrNull() ?: return false
        if (session.trip == null) session.restore(legacyTrip)
        executeDurableHandoff(legacyTrip.id, req)
        return true
    }

    fun runSplit(tripId: String, request: FlightSplitRequestDto) {
        if (splitPending) return
        val session = captureSession ?: return
        if (!consentsProvider().exactTrackRecording || incognitoProvider() != null) return
        lastSplitJob = scope.launch {
            executeDurableHandoff(tripId, request)
        }
    }

    suspend fun executeDurableHandoff(tripId: String, request: FlightSplitRequestDto) {
        val session = captureSession ?: return
        if (!consentsProvider().exactTrackRecording || incognitoProvider() != null) return
        if (!runMutex.tryLock()) return
        splitPending = true
        onBusyChanged(true)
        try {
            kotlinx.coroutines.yield()
            val consents = consentsProvider()
            val prefs = prefsProvider()
            check(consents.exactTrackRecording && incognitoProvider() == null)
            val existingState = handoffStore.load(tripId)
            val initialLocalOnly = existingState?.localOnly
                ?: (session.isTripLocalOnly(tripId) || prefs.onDeviceOnly || !prefs.cloudTrackSync || !consents.cloudTrackSync)
            val state = handoffStore.begin(tripId, request, initialLocalOnly, clockMs())
            val landingMs = request.nextTripStartEpochMillis

            // Write legacy splitKey for backwards compatibility until handoff clears.
            val legacyKey = legacySplitKey(tripId)
            val legacyEncoded = splitJson.encodeToString(FlightSplitRequestDto.serializer(), request)
            localStorage.putString(legacyKey, legacyEncoded)
            when (localStorage.awaitPersistenceFor(setOf(legacyKey))) {
                false -> error("Flight split persistence failed")
                null -> localStorage.awaitPersistence()
                true -> Unit
            }

            // Persist any arriving landing/drive-out fixes durably BEFORE replay.
            val sinkJobs = mutableListOf<Job>()
            var sinkClosed = false
            val sink: ((DeviceLocationSample?) -> Unit)? = if (landingMs == null) null else { fix ->
                if (!sinkClosed && consentsProvider().exactTrackRecording && incognitoProvider() == null &&
                    (fix == null || (parseInstantMs(fix.recordedAt) ?: Long.MIN_VALUE) >= landingMs)
                ) {
                    val job = scope.launch {
                        sinkMutex.withLock {
                            if (!sinkClosed) handoffStore.appendBufferedFix(tripId, fix)
                        }
                    }
                    sinkJobs.add(job)
                }
            }

            var created: RoadTripDto? = null
            if (state.phase == FlightHandoffPhase.LOCAL_MOVED || state.phase == FlightHandoffPhase.RESUMING) {
                val nextId = state.resolvedNextTripId
                if (nextId != null && landingMs != null) {
                    val m = session.localTrackStore.getManifest(nextId)
                    created = if (m != null) {
                        RoadTripDto(
                            id = m.tripId, activityId = m.activityId, title = m.title,
                            captureMode = "GPS_RECORDING", status = "RECORDING",
                            startedAt = m.startedAt, rowVersion = 1L, createdAt = m.startedAt ?: "",
                            trackPointCount = m.sampleCount, lastSequenceNo = m.lastSequenceNo.takeIf { it >= 0L }
                        )
                    } else {
                        localOnlyTripDto(landingMs).copy(id = nextId, title = request.nextTripTitle ?: "Next leg")
                    }
                }
            } else {
                // Ensure session is bound to source trip if not already cleared.
                if (session.trip == null && state.phase == FlightHandoffPhase.PENDING_SEND) {
                    session.localTrackStore.getManifest(tripId)?.let { m ->
                        session.restore(
                            RoadTripDto(
                                id = m.tripId, activityId = m.activityId, title = m.title,
                                captureMode = "GPS_RECORDING", status = "RECORDING",
                                startedAt = m.startedAt, rowVersion = 1L, createdAt = m.startedAt ?: "",
                                trackPointCount = m.sampleCount, lastSequenceNo = m.lastSequenceNo.takeIf { it >= 0L }
                            )
                        )
                    }
                }
                val alreadyFinishedSource = session.trip == null &&
                    session.localTrackStore.getManifest(tripId)?.splitMutation == request.clientMutationId
                if (alreadyFinishedSource && state.resolvedNextTripId != null && landingMs != null) {
                    created = localOnlyTripDto(landingMs).copy(id = state.resolvedNextTripId, title = request.nextTripTitle ?: "Next leg")
                    handoffStore.markLocalMoved(tripId, state.resolvedNextTripId)
                } else {
                    var applied = false
                    session.finish(roadTripApi, FinishReason.FLIGHT_SPLIT, request.finishAtEpochMillis, tripId, sink) { local ->
                        check(consentsProvider().exactTrackRecording && incognitoProvider() == null)
                        request.nextTripStartEpochMillis?.let { session.localTrackStore.checkLandingBoundary(tripId, it) }
                        val latestState = handoffStore.load(tripId)
                        val alreadyCommittedRemote = latestState?.phase == FlightHandoffPhase.REMOTE_COMMITTED ||
                            latestState?.phase == FlightHandoffPhase.LOCAL_MOVED ||
                            latestState?.phase == FlightHandoffPhase.RESUMING
                        val nextId = if (alreadyCommittedRemote) {
                            latestState?.resolvedNextTripId
                        } else if (local) {
                            if (request.startNextTrip) "$tripId:after:${request.flightSegmentId}" else null
                        } else {
                            check(consentsProvider().cloudTrackSync && prefsProvider().cloudTrackSync && !prefsProvider().onDeviceOnly)
                            val response = autopilotApi.flightSplit(tripId, request)
                            check(
                                response.finishedTripId == tripId &&
                                    response.linkedFlightSegmentId == request.flightSegmentId &&
                                    response.operationId == request.clientMutationId
                            )
                            response.nextTripId
                        }
                        check(request.startNextTrip == (nextId != null))
                        // Durably persist REMOTE_COMMITTED BEFORE mutating local track store!
                        handoffStore.markRemoteCommitted(tripId, nextId, local)
                        if (nextId != null) {
                            val start = checkNotNull(request.nextTripStartEpochMillis)
                            val nextTrip = localOnlyTripDto(start).copy(id = nextId, title = request.nextTripTitle ?: "Next leg")
                            check(consentsProvider().exactTrackRecording && incognitoProvider() == null && session.trip?.id == tripId)
                            session.localTrackStore.moveLandingFixes(tripId, nextTrip, start, local, request.clientMutationId, clockMs())
                            handoffStore.markLocalMoved(tripId, nextId)
                            created = nextTrip
                        } else {
                            handoffStore.markLocalMoved(tripId, null)
                        }
                        applied = true
                    }
                    check(applied && session.trip == null)
                }
            }

            // Close sink cleanly and await every already-accepted durable fix append.
            sinkClosed = true
            sinkJobs.toList().forEach { it.join() }

            flightCoordinator.markExecuted(request.clientMutationId)
            onPromptCleared()

            val nextTrip = created
            if (nextTrip != null) {
                if (!consentsProvider().exactTrackRecording || incognitoProvider() != null) {
                    // Retain bufferedFixes if incognito/consent flipped mid-handoff so nothing is silently lost.
                    return
                }
                handoffStore.markResuming(tripId)
                val sel = selectedTripIdProvider()
                if (sel == null || sel == tripId) onSelectTrip(nextTrip)
                session.restore(nextTrip)
                session.begin(languageTagProvider(), stringsProvider())
                if (!session.running || session.lastFinishReason == FinishReason.STORAGE_FAILURE) {
                    onError(session.message ?: "Could not resume next leg")
                    return
                }
                val alreadySavedIds = session.localTrackStore.loadAllSamples(nextTrip.id).mapTo(mutableSetOf()) { it.sampleId }
                val durableFixes = handoffStore.load(tripId)?.bufferedFixes.orEmpty()
                val replayList = buildList<DeviceLocationSample?> {
                    for (entry in durableFixes) {
                        if (entry.discontinuity) {
                            add(null)
                        } else {
                            val s = entry.toDeviceSample()
                            if (s != null && s.clientSampleId !in alreadySavedIds) add(s)
                        }
                    }
                }
                if (replayList.isNotEmpty()) {
                    session.replayLandingFixes(nextTrip.id, replayList, stringsProvider())
                    session.awaitInFlightWrites()
                    if (!session.running || session.lastFinishReason == FinishReason.STORAGE_FAILURE || session.trip?.id != nextTrip.id) {
                        onError(session.message ?: "Failed persisting replayed landing fixes")
                        return
                    }
                }
                lastStartedNextLegTitle = nextTrip.title
            }

            // Clear durable handoff ONLY after next leg is running and all buffered fixes are persisted!
            handoffStore.clear(tripId)
            localStorage.remove(legacyKey)
            onRefreshTrips(setOfNotNull(tripId, nextTrip?.id))
            if (nextTrip == null && selectedTripIdProvider() == tripId) {
                val track = session.loadLocalTrack(tripId)
                onSetTrackView(track.first, track.second)
            }
            onRecomputePanels()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onError(e.message ?: e::class.simpleName)
        } finally {
            splitPending = false
            onBusyChanged(false)
            runMutex.unlock()
        }
    }
}
