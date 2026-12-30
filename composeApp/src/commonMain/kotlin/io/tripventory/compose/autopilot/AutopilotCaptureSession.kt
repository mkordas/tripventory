package io.tripventory.compose.autopilot

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.tripventory.compose.DeviceLocationError
import io.tripventory.compose.DeviceLocationRecorder
import io.tripventory.compose.DeviceLocationSample
import io.tripventory.compose.RoadTripApi
import io.tripventory.compose.RoadTripTrackAppendOfflinePayload
import io.tripventory.compose.RoadTripTrackAppendPayload
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripTrackPointRequestDto
import io.tripventory.shared.autopilot.AutopilotDiagnostics
import io.tripventory.shared.autopilot.AutopilotIntent
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotProfile
import io.tripventory.shared.autopilot.AutopilotSample
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.AutopilotStateMachine
import io.tripventory.shared.autopilot.AutopilotSystemState
import io.tripventory.shared.autopilot.GeoContextHint
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.PrivacyRedactionEngine
import io.tripventory.shared.autopilot.TransportClassifier
import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCommandResult
import io.tripventory.shared.autopilot.WatchCompanionSession
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock

/**
 * Account-scoped Autopilot & GPS capture session (AP02, AP03, AP04, AP16, AP18).
 *
 * Preserves ALL PR #1239 GPS stability guarantees:
 * - Lives in the account session across tab switches and lazy-item disposal.
 * - Counts durable local points BEFORE upload completes.
 * - Serializes local outbox writes independently of upload latency.
 * - Isolates conflicts per trip (one conflicted trip never blocks another).
 * - Drains accepted points before finishing a trip.
 * - Rejects late callbacks from stopped/replaced sessions or switched accounts.
 * - Clears matching capture BEFORE pending-delete disposal.
 * - Handles GPS_DISABLED & LOCATION_PERMISSION_REVOKED cleanly, never showing Active + Resume together.
 */
class AutopilotCaptureSession(
    private val recorder: DeviceLocationRecorder,
    private val scope: CoroutineScope,
    private val outbox: OfflineOutbox,
    private val accountId: String = "local",
    private val classifier: TransportClassifier = TransportClassifier(),
    private val privacyEngine: PrivacyRedactionEngine = PrivacyRedactionEngine(),
    private val flushQueue: suspend () -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val writeMutex = Mutex()
    private var generation = 0L
    private var nextSequence = 0L
    private var sessionStartedMs = 0L
    private var stateMachine = AutopilotStateMachine(sessionId = "idle", accountId = accountId)
    private var watchSession = WatchCompanionSession("idle")
    private val localSamples = mutableListOf<AutopilotSample>()
    private var privacyZones: List<LocalPrivacyZone> = emptyList()
    private var lockScreenPrivate: Boolean = true
    private var lastPlaceName: String? = null
    private var lastPlaceScore: Double? = null
    private var discoveryCount: Int = 0

    var trip by mutableStateOf<RoadTripDto?>(null)
        private set

    var running by mutableStateOf(false)
        private set

    var profile by mutableStateOf(AutopilotProfile.SMART)
        private set

    var systemState by mutableStateOf(AutopilotSystemState.IDLE)
        private set

    var intent by mutableStateOf(AutopilotIntent.OFF)
        private set

    var message by mutableStateOf<String?>(null)
        private set

    var currentMode by mutableStateOf(AutopilotMode.UNKNOWN)
        private set

    var liveSegments by mutableStateOf<List<AutopilotSegment>>(emptyList())
        private set

    var diagnostics by mutableStateOf<AutopilotDiagnostics?>(null)
        private set

    fun restore(incoming: RoadTripDto) {
        val current = trip
        if (current != null && current.id == incoming.id) {
            val bestCount = maxOf(current.trackPointCount, incoming.trackPointCount)
            val bestSeq = maxOf(current.lastSequenceNo ?: -1L, incoming.lastSequenceNo ?: -1L).takeIf { it >= 0L }
            trip = incoming.copy(trackPointCount = bestCount, lastSequenceNo = bestSeq)
            nextSequence = maxOf(nextSequence, (bestSeq ?: -1L) + 1L)
            return
        }
        trip = incoming
        nextSequence = (incoming.lastSequenceNo ?: -1L) + 1L
        scope.launch {
            val queued = queuedPointsFor(incoming.id)
            if (queued.isNotEmpty()) {
                val maxQueuedSeq = queued.maxOf { it.sequenceNo }
                nextSequence = maxOf(nextSequence, maxQueuedSeq + 1L)
                val baseCount = maxOf(incoming.trackPointCount, maxQueuedSeq + 1L)
                trip = trip?.takeIf { it.id == incoming.id }?.copy(trackPointCount = baseCount, lastSequenceNo = maxQueuedSeq)
                stateMachine.updateSyncCounts(baseCount, queued.size.toLong())
                diagnostics = stateMachine.diagnostics()
            }
        }
    }

    fun selectProfile(newProfile: AutopilotProfile) {
        profile = newProfile
        stateMachine.setProfile(newProfile, nowMs())
        diagnostics = stateMachine.diagnostics(nowMs())
    }

    fun setPrivacyZones(zones: List<LocalPrivacyZone>) {
        privacyZones = zones
    }

    fun setLockScreenPrivate(private: Boolean) {
        lockScreenPrivate = private
        publishCompanionState()
    }

    fun recordDiscovery(name: String, score: Double?) {
        discoveryCount += 1
        lastPlaceName = name
        lastPlaceScore = score
        publishCompanionState()
    }

    fun enterIncognito(preset: IncognitoPreset, endOfLocalDayMs: Long) {
        val until = privacyEngine.incognitoExpiryMs(preset, nowMs(), endOfLocalDayMs)
        stateMachine.enterIncognito(until, nowMs())
        syncStateFields()
        publishCompanionState()
    }

    fun exitIncognito(resumeRecording: Boolean = true) {
        stateMachine.exitIncognito(nowMs(), resumeRecording)
        syncStateFields()
        publishCompanionState()
    }

    fun pause() {
        generation++
        recorder.stop()
        running = false
        stateMachine.pause("USER_PAUSED", nowMs())
        syncStateFields()
        publishCompanionState()
    }

    fun begin(
        languageTag: String,
        strings: UiStrings,
        onPermissionDenied: (() -> Unit)? = null
    ) {
        val active = trip ?: return
        if (running) return
        val token = ++generation
        if (sessionStartedMs == 0L) sessionStartedMs = nowMs()
        if (stateMachine.sessionId != active.id) {
            stateMachine = AutopilotStateMachine(active.id, accountId, profile)
            watchSession = WatchCompanionSession(active.id)
        }
        val startTs = nowMs()
        stateMachine.onGpsEnabled(startTs)
        stateMachine.onPermissionRestored(startTs)
        stateMachine.startRecording(startTs)
        running = true
        message = null
        syncStateFields()
        publishCompanionState()

        recorder.start(
            languageTag = languageTag,
            onSample = { sample ->
                if (token != generation || trip?.id != active.id) return@start
                handleSample(active.id, token, sample, strings)
            },
            onError = { error ->
                if (token != generation) return@start
                running = false
                recorder.stop()
                when (error) {
                    DeviceLocationError.GPS_DISABLED, DeviceLocationError.GPS_PROVIDER_UNAVAILABLE ->
                        stateMachine.onGpsDisabled(nowMs())
                    DeviceLocationError.LOCATION_PERMISSION_REVOKED,
                    DeviceLocationError.ANDROID_BACKGROUND_RECORDING_DENIED,
                    DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED,
                    DeviceLocationError.IOS_LOCATION_ALWAYS_REQUIRED,
                    DeviceLocationError.PRECISE_LOCATION_REQUIRED -> {
                        stateMachine.onPermissionRevoked(nowMs())
                        onPermissionDenied?.invoke()
                    }
                    DeviceLocationError.PLATFORM_ERROR -> stateMachine.pause("PLATFORM_ERROR", nowMs())
                }
                message = when (error) {
                    DeviceLocationError.GPS_DISABLED -> strings.text(UiTextWorld.GPS_DISABLED)
                    DeviceLocationError.LOCATION_PERMISSION_REVOKED -> strings.text(UiTextWorld.GPS_PERMISSION_REVOKED)
                    else -> strings.text(UiTextWorld.GPS_PROVIDER_UNAVAILABLE)
                }
                syncStateFields()
                publishCompanionState()
            }
        )
    }

    private fun handleSample(
        tripId: String,
        token: Long,
        sample: DeviceLocationSample,
        strings: UiStrings
    ) {
        // Respect user-defined privacy zones: never persist samples inside protected areas.
        if (privacyZones.any { it.contains(sample.latitude, sample.longitude) }) return
        if (stateMachine.intent == AutopilotIntent.INCOGNITO || stateMachine.intent == AutopilotIntent.PAUSED) return

        val tsMs = nowMs()
        val seq = nextSequence++
        val apSample = AutopilotSample(
            sampleId = sample.clientSampleId,
            sessionId = tripId,
            accountId = accountId,
            sequenceNo = seq,
            epochMillis = tsMs,
            zoneId = "UTC",
            localDate = sample.recordedAt.take(10),
            latitude = sample.latitude,
            longitude = sample.longitude,
            accuracyMeters = sample.accuracyMeters,
            altitudeMeters = sample.altitudeMeters,
            speedMps = sample.speedMetersPerSecond,
            headingDeg = sample.headingDegrees,
            isMock = sample.isMock,
            source = "GPS"
        )
        if (!stateMachine.onSample(apSample, GeoContextHint())) return

        scope.launch {
            writeMutex.withLock {
                if (token != generation || trip?.id != tripId) return@withLock
                val point = RoadTripTrackPointRequestDto(
                    clientSampleId = sample.clientSampleId,
                    sequenceNo = seq,
                    recordedAt = sample.recordedAt,
                    latitude = sample.latitude,
                    longitude = sample.longitude,
                    accuracyMeters = sample.accuracyMeters,
                    altitudeMeters = sample.altitudeMeters,
                    speedMetersPerSecond = sample.speedMetersPerSecond,
                    headingDegrees = sample.headingDegrees
                )
                val payload = json.encodeToString(
                    RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(tripId, listOf(point)))
                )
                try {
                    outbox.enqueue(
                        mutationType = "ROAD_TRIP_TRACK_APPEND",
                        payloadJson = payload,
                        createdAtEpochMillis = tsMs,
                        clientMutationId = sample.clientSampleId
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Fail closed: stop recording without counting an unsaved fix (PR #1239 invariant).
                    generation++
                    running = false
                    recorder.stop()
                    nextSequence = seq
                    message = strings.text(UiTextWorld.GPS_QUEUE_WAITING)
                    stateMachine.pause("LOCAL_STORAGE_FAILED", nowMs())
                    syncStateFields()
                    return@withLock
                }

                // Only AFTER durable local persistence succeed do we increment point counts.
                val cur = trip
                if (cur != null && cur.id == tripId) {
                    trip = cur.copy(
                        trackPointCount = cur.trackPointCount + 1L,
                        lastSequenceNo = seq
                    )
                }
                stateMachine.incrementDurablePoint()
                localSamples += apSample
                if (localSamples.size > MAX_IN_MEMORY_SAMPLES) localSamples.removeAt(0)
                val prev = if (localSamples.size >= 2) localSamples[localSamples.size - 2] else null
                currentMode = classifier.classifySample(apSample, prev).mode
                liveSegments = classifier.segment(tripId, localSamples)
                syncStateFields()
                publishCompanionState()
            }

            // Decouple network upload from local write lock (PR #1239 guarantee).
            runCatching { flushQueue() }
            val pending = runCatching { queuedPointsFor(tripId).size.toLong() }.getOrDefault(0L)
            stateMachine.updateSyncCounts(trip?.trackPointCount ?: 0L, pending)
            diagnostics = stateMachine.diagnostics(nowMs())
        }
    }

    suspend fun finish(api: RoadTripApi) {
        val active = trip ?: return
        val finishToken = ++generation
        running = false
        recorder.stop()
        stateMachine.beginFinish(nowMs())
        syncStateFields()
        try {
            flushQueue()
            if (hasQueuedPointsFor(active.id)) {
                error("Accepted points are still waiting in the offline queue")
            }
            api.stopRecording(active.id)
            withContext(NonCancellable) {
                if (finishToken == generation) {
                    stateMachine.completeFinish(nowMs())
                    LiveActivityBridge.end()
                    clear()
                }
            }
        } catch (e: Exception) {
            stateMachine.pause("FINISH_DEFERRED", nowMs())
            syncStateFields()
            throw e
        }
    }

    fun applyWatchCommand(envelope: WatchCommandEnvelope, connected: Boolean): WatchCommandResult {
        val res = watchSession.applyCommand(envelope, nowMs(), connected, stateMachine)
        if (res is WatchCommandResult.Applied) {
            running = stateMachine.intent == AutopilotIntent.RECORDING
            syncStateFields()
            publishCompanionState()
        }
        return res
    }

    fun clear() {
        generation++
        running = false
        recorder.stop()
        trip = null
        nextSequence = 0L
        sessionStartedMs = 0L
        localSamples.clear()
        liveSegments = emptyList()
        currentMode = AutopilotMode.UNKNOWN
        lastPlaceName = null
        lastPlaceScore = null
        discoveryCount = 0
        stateMachine.stopAndTurnOff(nowMs(), "CLEARED")
        LiveActivityBridge.end()
        syncStateFields()
    }

    /** Ensure never simultaneously Active and Resume (PR #1239 + AP02 invariant). */
    fun hasConflictingActiveAndResume(): Boolean = stateMachine.isShowingSimultaneousActiveAndResume()

    private suspend fun queuedPointsFor(tripId: String): List<RoadTripTrackPointRequestDto> = outbox.pending()
        .asSequence()
        .filter { it.mutationType == "ROAD_TRIP_TRACK_APPEND" && it.state != MutationState.CONFLICT }
        .mapNotNull { m ->
            runCatching { json.decodeFromString<RoadTripTrackAppendOfflinePayload>(m.payloadJson).roadTripTrackAppend }.getOrNull()
        }
        .filter { it.tripId == tripId }
        .flatMap { it.points.asSequence() }
        .toList()

    private suspend fun hasQueuedPointsFor(tripId: String): Boolean = outbox.pending().any { m ->
        m.mutationType == "ROAD_TRIP_TRACK_APPEND" &&
            runCatching { json.decodeFromString<RoadTripTrackAppendOfflinePayload>(m.payloadJson).roadTripTrackAppend.tripId == tripId }
                .getOrDefault(false)
    }

    private fun syncStateFields() {
        systemState = stateMachine.state
        intent = stateMachine.intent
        diagnostics = stateMachine.diagnostics(nowMs())
    }

    private fun publishCompanionState() {
        val active = trip ?: return
        val distKm = liveSegments.sumOf { it.distanceMeters } / 1000.0
        val elapsedMin = if (sessionStartedMs > 0L) ((nowMs() - sessionStartedMs) / 60_000L).coerceAtLeast(0L) else 0L
        val safeTitle = if (lockScreenPrivate) "Active trip" else active.title
        LiveActivityBridge.update(
            LiveActivitySnapshot(
                sessionId = active.id,
                title = safeTitle,
                dayNumber = 1,
                elapsedMinutes = elapsedMin,
                distanceKm = kotlin.math.round(distKm * 100.0) / 100.0,
                discoveryCount = discoveryCount,
                lastPlaceName = if (lockScreenPrivate) null else lastPlaceName,
                lastPlaceScore = if (lockScreenPrivate) null else lastPlaceScore,
                paused = intent == AutopilotIntent.PAUSED,
                offline = false,
                lockScreenPrivate = lockScreenPrivate
            )
        )
        WatchCompanionBridge.publishState(
            watchSession.projectState(
                stateMachine = stateMachine,
                connected = true,
                batteryPercent = null,
                lastSyncEpochMillis = nowMs(),
                dayNumber = 1,
                distanceKm = kotlin.math.round(distKm * 100.0) / 100.0,
                discoveryCount = discoveryCount,
                lastPlaceName = lastPlaceName,
                lastPlaceScore = lastPlaceScore,
                lockScreenPrivate = lockScreenPrivate
            )
        )
    }

    private fun nowMs(): Long = Clock.System.now().toEpochMilliseconds()

    companion object {
        private const val MAX_IN_MEMORY_SAMPLES = 2_000
    }
}
