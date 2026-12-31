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
import io.tripventory.shared.autopilot.IncognitoPreset
import io.tripventory.shared.autopilot.LocalGeoContextResolver
import io.tripventory.shared.autopilot.LocalPrivacyZone
import io.tripventory.shared.autopilot.PrivacyRedactionEngine
import io.tripventory.shared.autopilot.TransportClassifier
import io.tripventory.shared.autopilot.WatchCommandEnvelope
import io.tripventory.shared.autopilot.WatchCommandResult
import io.tripventory.shared.autopilot.WatchCompanionSession
import io.tripventory.shared.offline.MutationState
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineOutbox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.time.Clock
import kotlin.time.Instant

/** Explicit reason why a recording session finished. */
enum class FinishReason {
    USER_FINISH,
    FLIGHT_SPLIT,
    CONSENT_REVOKED,
    ACCOUNT_SWITCH,
    STORAGE_FAILURE
}

@Serializable
private data class StoredLocalTrack(
    val tripId: String,
    val localOnly: Boolean,
    val samples: List<AutopilotSample> = emptyList(),
    val completedSegments: List<AutopilotSegment> = emptyList()
)

@Serializable
private data class LocalOnlyTripSet(
    val tripIds: Set<String> = emptySet()
)

/**
 * Account-scoped Autopilot & GPS capture session (AP02, AP03, AP04, AP16, AP18).
 *
 * Preserves ALL PR #1239 GPS stability guarantees and Fix-All invariants (F02, F06, F07, F08):
 * - Separates durable local track storage from [OfflineOutbox]; cloud upload runs ONLY when
 *   `!onDeviceOnly && cloudTrackSync` AND the trip was not recorded local-only.
 * - Atomic [finish]: stops accepting new samples, stops native recorder, drains ALL in-flight
 *   sample persistence jobs BEFORE incrementing [generation], preventing dropped tail fixes.
 * - Uses real `sample.recordedAt` timestamps and [LocalGeoContextResolver] (zero empty hints).
 * - Preserves completed segments independently of the rolling in-memory sample window.
 * - Distinguishes waiting-for-fix (`ARMED`) from live-with-fix (`ACTIVE`/`MOVING`).
 */
class AutopilotCaptureSession(
    private val recorder: DeviceLocationRecorder,
    private val scope: CoroutineScope,
    private val outbox: OfflineOutbox,
    private val accountId: String = "local",
    private val localStorage: OfflineCacheStorage? = null,
    private val classifier: TransportClassifier = TransportClassifier(),
    private val privacyEngine: PrivacyRedactionEngine = PrivacyRedactionEngine(),
    private val contextResolverProvider: () -> LocalGeoContextResolver = { LocalGeoContextResolver() },
    private val onDeviceOnlyProvider: () -> Boolean = { true },
    private val cloudTrackSyncProvider: () -> Boolean = { false },
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val onSamplePersisted: ((AutopilotSample) -> Unit)? = null,
    private val flushQueue: suspend () -> Unit
) {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private val writeMutex = Mutex()
    private val finishMutex = Mutex()
    private val pendingWriteCount = MutableStateFlow(0)
    private val localOnlyKey = "tripventory.autopilot.local_only_trips.v1.$accountId"
    val localTrackStore = AutopilotLocalTrackStore(localStorage, accountId)

    @kotlin.concurrent.Volatile private var generation = 0L
    @kotlin.concurrent.Volatile private var acceptingSamples = false
    private var handoffSink: ((DeviceLocationSample?) -> Unit)? = null
    @kotlin.concurrent.Volatile private var nextSequence = 0L
    private var sessionStartedMs = 0L
    // In-memory ordering only: never persist an interruption counter or timestamp.
    private var discontinuityEpoch = 0L
    private var queuedDropTripId: String? = null
    private var stateMachine = AutopilotStateMachine(sessionId = "idle", accountId = accountId)
    private var watchSession = WatchCompanionSession("idle")
    private val rollingSamples = mutableListOf<AutopilotSample>()
    private var archivedSegments: List<AutopilotSegment> = emptyList()
    private var archivedSampleCount = 0L
    private var privacyZones: List<LocalPrivacyZone> = emptyList()
    private var lockScreenPrivate: Boolean = true
    private var lastPlaceName: String? = null
    private var lastPlaceScore: Double? = null
    private var discoveryCount: Int = 0
    private val localOnlyTripIds = mutableSetOf<String>()

    var trip by mutableStateOf<RoadTripDto?>(null)
        private set

    var running by mutableStateOf(false)
        private set

    var waitingForFix by mutableStateOf(false)
        private set

    var hasReceivedFix by mutableStateOf(false)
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

    var currentSamples by mutableStateOf<List<AutopilotSample>>(emptyList())
        private set

    var diagnostics by mutableStateOf<AutopilotDiagnostics?>(null)
        private set

    var lastFinishReason by mutableStateOf<FinishReason?>(null)
        private set

    init {
        loadLocalOnlyTrips()
    }

    fun isTripLocalOnly(tripId: String): Boolean =
        tripId in localOnlyTripIds || localTrackStore.getManifest(tripId)?.localOnly == true

    fun listLocalTrips(): List<RoadTripDto> = localTrackStore.listLocalTrips()

    fun loadAllDurableSamples(tripId: String): List<AutopilotSample> = localTrackStore.loadAllSamples(tripId)

    fun getPrivacyZones(): List<LocalPrivacyZone> = privacyZones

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
        val manifest = localTrackStore.getManifest(incoming.id)
        if (manifest != null) {
            if (manifest.localOnly) markTripLocalOnly(incoming.id)
            val persistedTail = localTrackStore.loadTailSamples(incoming.id, MAX_IN_MEMORY_SAMPLES)
            val storedSegs = localTrackStore.loadSegments(incoming.id)
            // Keep a segment straddling the rolling limit intact in the archive.
            val boundary = persistedTail.firstOrNull()?.sequenceNo
            val crossing = storedSegs.firstOrNull {
                boundary != null && !it.isPrivate && !it.manualOverride &&
                    it.startSequenceNo < boundary && it.endSequenceNo >= boundary
            }
            val tail = if (crossing == null) persistedTail else persistedTail.dropWhile { it.sequenceNo <= crossing.endSequenceNo }
            rollingSamples.clear()
            rollingSamples.addAll(tail)
            val tailStart = tail.firstOrNull()?.sequenceNo
            archivedSegments = storedSegs.filter {
                it.isPrivate || it.manualOverride || tailStart == null || it.endSequenceNo < tailStart
            }
            archivedSampleCount = (manifest.sampleCount - tail.size).coerceAtLeast(0L)
            currentSamples = rollingSamples.toList()
            if (storedSegs.isNotEmpty()) {
                liveSegments = storedSegs
            } else if (tail.isNotEmpty()) {
                recomputeSegments(incoming.id)
            }
            if (manifest.lastSequenceNo >= 0L) {
                nextSequence = maxOf(nextSequence, manifest.lastSequenceNo + 1L)
                val baseCount = maxOf(incoming.trackPointCount, manifest.sampleCount)
                trip = trip?.takeIf { it.id == incoming.id }?.copy(
                    trackPointCount = baseCount,
                    lastSequenceNo = manifest.lastSequenceNo
                )
            }
        }
        scope.launch {
            val queued = queuedPointsFor(incoming.id)
            if (queued.isNotEmpty()) {
                val maxQueuedSeq = queued.maxOf { it.sequenceNo }
                nextSequence = maxOf(nextSequence, maxQueuedSeq + 1L)
                val baseCount = maxOf(trip?.trackPointCount ?: incoming.trackPointCount, maxQueuedSeq + 1L)
                trip = trip?.takeIf { it.id == incoming.id }?.copy(trackPointCount = baseCount, lastSequenceNo = maxQueuedSeq)
                stateMachine.updateSyncCounts(baseCount, queued.size.toLong())
                diagnostics = stateMachine.diagnostics(nowMs())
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

    /**
     * When `onDeviceOnly` is turned ON, immediately purge queued unsynced track uploads ONLY for
     * the current session trip and trips marked local-only (NEVER deleting unrelated Road Trips
     * or other mutation types from the shared outbox).
     */
    suspend fun enforceOnDeviceOnlyPurge(targetTripId: String? = null) = writeMutex.withLock {
        val activeId = targetTripId ?: trip?.id
        if (activeId != null) markTripLocalOnly(activeId)
        val scopedTripIds = buildSet {
            addAll(localOnlyTripIds)
            if (activeId != null) add(activeId)
        }
        if (scopedTripIds.isNotEmpty()) {
            outbox.replaceMatching(emptyList()) { m ->
                m.mutationType == "ROAD_TRIP_TRACK_APPEND" &&
                    runCatching {
                        json.decodeFromString<RoadTripTrackAppendOfflinePayload>(m.payloadJson).roadTripTrackAppend.tripId in scopedTripIds
                    }.getOrDefault(false)
            }
        }
        val pending = runCatching { trip?.id?.let { queuedPointsFor(it).size.toLong() } ?: 0L }.getOrDefault(0L)
        stateMachine.updateSyncCounts(trip?.trackPointCount ?: 0L, pending)
        diagnostics = stateMachine.diagnostics(nowMs())
    }

    /** Native recorder callbacks and this controller run on the UI scope. The epoch prevents
     * an earlier accepted but queued public sample from consuming a newer privacy boundary. */
    private fun markDiscontinuity(tripId: String) {
        discontinuityEpoch++
        try {
            localTrackStore.markDiscontinuity(tripId)
        } catch (_: Exception) {
            acceptingSamples = false
            generation++
            running = false
            waitingForFix = false
            recorder.stop()
            lastFinishReason = FinishReason.STORAGE_FAILURE
            stateMachine.pause("LOCAL_STORAGE_FAILED", nowMs())
            syncStateFields()
        }
    }

    fun enterIncognito(preset: IncognitoPreset, endOfLocalDayMs: Long) {
        trip?.id?.let { markDiscontinuity(it) }
        val until = privacyEngine.incognitoExpiryMs(preset, nowMs(), endOfLocalDayMs)
        acceptingSamples = false
        recorder.stop()
        running = false
        waitingForFix = false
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
        trip?.id?.let { markDiscontinuity(it) }
        acceptingSamples = false
        generation++
        recorder.stop()
        running = false
        waitingForFix = false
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
        nextSequence = maxOf(nextSequence, (localTrackStore.getManifest(active.id)?.lastSequenceNo ?: -1L) + 1L)
        // Every restart is an unobserved interval, even if incognito was shorter than the gap heuristic.
        lastFinishReason = null
        if (active.trackPointCount > 0L || localTrackStore.getManifest(active.id)?.sampleCount?.let { it > 0L } == true ||
            localTrackStore.hasPendingDiscontinuity(active.id)) markDiscontinuity(active.id)
        if (lastFinishReason == FinishReason.STORAGE_FAILURE) return
        val token = ++generation
        acceptingSamples = true
        lastFinishReason = null
        if (sessionStartedMs == 0L) sessionStartedMs = nowMs()
        if (stateMachine.sessionId != active.id) {
            stateMachine = AutopilotStateMachine(active.id, accountId, profile)
            watchSession = WatchCompanionSession(active.id)
        }
        // If recording starts while onDeviceOnly or without cloudTrackSync, bind this trip as local-only.
        if (onDeviceOnlyProvider() || !cloudTrackSyncProvider()) {
            markTripLocalOnly(active.id)
        }
        val startTs = nowMs()
        stateMachine.onGpsEnabled(startTs)
        stateMachine.onPermissionRestored(startTs)
        stateMachine.arm(startTs)
        running = true
        waitingForFix = !hasReceivedFix
        message = null
        syncStateFields()
        publishCompanionState()

        try {
            recorder.start(
                languageTag = languageTag,
                onSample = { sample ->
                    if (token != generation || trip?.id != active.id) return@start
                    val sink = handoffSink
                    if (sink != null) {
                        sink(sample.takeUnless { privacyZones.any { z -> z.contains(it.latitude, it.longitude) } })
                        return@start
                    }
                    if (!acceptingSamples) return@start
                    handleSample(active.id, token, sample, strings)
                },
                onError = { error ->
                    if (token != generation) return@start
                    if (handoffSink != null) {
                        handoffSink = null
                        generation++
                    }
                    markDiscontinuity(active.id)
                    acceptingSamples = false
                    running = false
                    waitingForFix = false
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
        } catch (t: Throwable) {
            acceptingSamples = false
            running = false
            waitingForFix = false
            runCatching { recorder.stop() }
            stateMachine.pause("START_FAILED", nowMs())
            message = t.message ?: strings.text(UiTextWorld.GPS_PROVIDER_UNAVAILABLE)
            syncStateFields()
            publishCompanionState()
        }
    }

    private fun handleSample(
        tripId: String,
        token: Long,
        sample: DeviceLocationSample,
        strings: UiStrings
    ) {
        if (!acceptingSamples) return
        // Respect user-defined privacy zones: never persist samples inside protected areas.
        if (privacyZones.any { it.contains(sample.latitude, sample.longitude) }) {
            markDiscontinuity(tripId)
            return
        }
        if (stateMachine.intent == AutopilotIntent.INCOGNITO || stateMachine.intent == AutopilotIntent.PAUSED) return

        val acceptedEpoch = discontinuityEpoch
        val sampleEpochMs = parseSampleEpochMillis(sample.recordedAt)
        val localTime = io.tripventory.shared.autopilot.captureLocalTime(sampleEpochMs)
        var apSample = AutopilotSample(
            sampleId = sample.clientSampleId,
            sessionId = tripId,
            accountId = accountId,
            sequenceNo = nextSequence, // definitive durable sequence is allocated under the write lock
            epochMillis = sampleEpochMs,
            zoneId = localTime.first,
            localDate = localTime.second,
            latitude = sample.latitude,
            longitude = sample.longitude,
            accuracyMeters = sample.accuracyMeters,
            altitudeMeters = sample.altitudeMeters,
            speedMps = sample.speedMetersPerSecond,
            headingDeg = sample.headingDegrees,
            isMock = sample.isMock,
            source = "GPS",
            discontinuityBefore = localTrackStore.hasPendingDiscontinuity(tripId)
        )
        val hint = contextResolverProvider().resolve(apSample, rollingSamples)
        if (stateMachine.intent == AutopilotIntent.ARMED || stateMachine.intent == AutopilotIntent.OFF) {
            stateMachine.startRecording(sampleEpochMs)
        }
        if (!stateMachine.onSample(apSample, hint)) return

        pendingWriteCount.update { it + 1 }
        scope.launch {
            var effectiveSyncAllowed = false
            try {
                writeMutex.withLock {
                    if (token != generation || trip?.id != tripId) return@withLock
                    // A zone may have been added after the native callback but while waiting for
                    // this lock. Do not retain or upload that fix, and do not allocate a sequence.
                    if (privacyZones.any { it.contains(apSample.latitude, apSample.longitude) }) {
                        queuedDropTripId = tripId
                        markDiscontinuity(tripId)
                        return@withLock
                    }
                    val seq = nextSequence
                    apSample = apSample.copy(sequenceNo = seq)
                    effectiveSyncAllowed = !onDeviceOnlyProvider() && cloudTrackSyncProvider() && tripId !in localOnlyTripIds
                    // 1. Always persist locally FIRST into the chunked O(1) store (independent of cloud outbox & network).
                    try {
                        val activeTripDto = trip ?: RoadTripDto(
                            id = tripId,
                            activityId = "local-act-$tripId",
                            title = "Local recording",
                            captureMode = "GPS_RECORDING",
                            status = "RECORDING",
                            rowVersion = 1L,
                            createdAt = sample.recordedAt
                        )
                        val localOnlyFlag = tripId in localOnlyTripIds || !effectiveSyncAllowed
                        // No sampled point inside the zone is necessary to cross it: inspect the
                        // previous durable public fix, after earlier queued writes have drained.
                        val manifest = localTrackStore.getManifest(tripId)
                        val previousLat = manifest?.lastLat ?: rollingSamples.lastOrNull()?.latitude
                        val previousLon = manifest?.lastLon ?: rollingSamples.lastOrNull()?.longitude
                        val crossesZone = previousLat != null && previousLon != null && privacyZones.any {
                            it.crossesEdge(previousLat, previousLon, apSample.latitude, apSample.longitude)
                        }
                        apSample = localTrackStore.appendSampleAfterDiscontinuity(
                            activeTripDto, apSample.copy(discontinuityBefore = crossesZone || queuedDropTripId == tripId || (apSample.discontinuityBefore && acceptedEpoch != discontinuityEpoch)), localOnlyFlag, sampleEpochMs,
                            eligibleToConsume = acceptedEpoch == discontinuityEpoch
                        ) ?: return@withLock
                        if (token != generation || trip?.id != tripId) return@withLock
                        nextSequence = maxOf(nextSequence, seq + 1L)
                        if (queuedDropTripId == tripId) queuedDropTripId = null
                        // A zone may become active while the earlier, authorized local write
                        // is committing. Retain the already-issued owner-local fix; never
                        // publish it, feed discoveries/flight inference, or upload it.
                        if (privacyZones.any { it.contains(apSample.latitude, apSample.longitude) }) {
                            queuedDropTripId = tripId
                            markDiscontinuity(tripId)
                            effectiveSyncAllowed = false
                            trip = trip?.takeIf { it.id == tripId }?.copy(
                                trackPointCount = (trip?.trackPointCount ?: 0L) + 1L,
                                lastSequenceNo = seq
                            )
                            return@withLock
                        }
                        rollingSamples += apSample
                        if (rollingSamples.size > MAX_IN_MEMORY_SAMPLES) {
                            val overflow = rollingSamples.take(ROLLING_TRIM_CHUNK)
                            val resolver = contextResolverProvider()
                            val overflowHints = overflow.associate { s -> s.sampleId to resolver.resolve(s, overflow) }
                            val overflowSegs = classifier.segment(tripId, overflow, overflowHints)
                            archivedSegments = mergeSegmentLists(archivedSegments, overflowSegs)
                            archivedSampleCount += overflow.size
                            repeat(ROLLING_TRIM_CHUNK) { rollingSamples.removeAt(0) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        handleStorageFailure(seq, strings)
                        return@withLock
                    }

                    // 2. Re-check sync permission under writeMutex right before outbox enqueue.
                    effectiveSyncAllowed = !onDeviceOnlyProvider() && cloudTrackSyncProvider() && tripId !in localOnlyTripIds
                    if (token != generation || trip?.id != tripId) return@withLock
                    if (effectiveSyncAllowed) {
                        val point = RoadTripTrackPointRequestDto(
                            clientSampleId = sample.clientSampleId,
                            sequenceNo = seq,
                            recordedAt = sample.recordedAt,
                            latitude = sample.latitude,
                            longitude = sample.longitude,
                            accuracyMeters = sample.accuracyMeters,
                            altitudeMeters = sample.altitudeMeters,
                            speedMetersPerSecond = sample.speedMetersPerSecond,
                            headingDegrees = sample.headingDegrees,
                            discontinuityBefore = apSample.discontinuityBefore
                        )
                        val payload = json.encodeToString(
                            RoadTripTrackAppendOfflinePayload(RoadTripTrackAppendPayload(tripId, listOf(point)))
                        )
                        try {
                            outbox.enqueue(
                                mutationType = "ROAD_TRIP_TRACK_APPEND",
                                payloadJson = payload,
                                createdAtEpochMillis = sampleEpochMs,
                                clientMutationId = sample.clientSampleId
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            handleStorageFailure(seq, strings)
                            return@withLock
                        }
                    }

                    // 3. Only AFTER durable persistence succeeds (and session still current) increment visible counts.
                    if (token != generation || trip?.id != tripId) return@withLock
                    hasReceivedFix = true
                    waitingForFix = false
                    val cur = trip
                    if (cur != null && cur.id == tripId) {
                        trip = cur.copy(
                            trackPointCount = cur.trackPointCount + 1L,
                            lastSequenceNo = seq
                        )
                    }
                    stateMachine.incrementDurablePoint()
                    currentSamples = rollingSamples.toList()
                    val prev = if (rollingSamples.size >= 2) rollingSamples[rollingSamples.size - 2] else null
                    val stepHint = contextResolverProvider().resolve(apSample, rollingSamples)
                    currentMode = classifier.classifySample(apSample, prev.takeUnless { apSample.discontinuityBefore }, stepHint).mode
                    recomputeSegments(tripId)
                    syncStateFields()
                    publishCompanionState()
                    onSamplePersisted?.invoke(apSample)
                }

                // 4. Decouple network upload from local write lock (PR #1239) & skip if local-only!
                if (effectiveSyncAllowed && !onDeviceOnlyProvider() && cloudTrackSyncProvider() && tripId !in localOnlyTripIds) {
                    runCatching { flushQueue() }
                }
                val pending = if (effectiveSyncAllowed) {
                    runCatching { queuedPointsFor(tripId).size.toLong() }.getOrDefault(0L)
                } else {
                    0L
                }
                stateMachine.updateSyncCounts(trip?.trackPointCount ?: 0L, pending)
                diagnostics = stateMachine.diagnostics(nowMs())
            } finally {
                pendingWriteCount.update { (it - 1).coerceAtLeast(0) }
            }
        }
    }

    /** Wait for all currently accepted in-flight sample writes (useful for tests & atomic finish). */
    suspend fun awaitInFlightWrites() {
        pendingWriteCount.first { it == 0 }
    }

    /**
     * Atomic finish boundary (F07):
     * 1. Stop accepting new samples and stop recorder immediately.
     * 2. Drain EVERY accepted in-flight write BEFORE advancing generation.
     * 3. For cloud-synced trips, flush outbox and call `api.stopRecording`.
     * 4. For local-only trips, complete strictly on device without network upload.
     */
    suspend fun finish(
        api: RoadTripApi,
        reason: FinishReason = FinishReason.USER_FINISH,
        splitAtMs: Long? = null,
        expectedTripId: String? = null,
        onLandingSample: ((DeviceLocationSample?) -> Unit)? = null,
        commitSplit: (suspend (Boolean) -> Unit)? = null
    ) {
        finishMutex.withLock {
            val active = trip ?: return
            if (commitSplit != null) check(active.id == expectedTripId && splitAtMs != null)
            val originalGeneration = generation
            acceptingSamples = false
            running = false
            waitingForFix = false
            handoffSink = onLandingSample
            if (handoffSink == null) recorder.stop()
            stateMachine.beginFinish(nowMs())
            syncStateFields()

            // Drain accepted writes BEFORE changing generation so tail samples are never dropped!
            try {
                awaitInFlightWrites()
                if (lastFinishReason == FinishReason.STORAGE_FAILURE) {
                    error("Recording stopped due to local storage failure before finish completed")
                }
                check(generation == originalGeneration && trip?.id == active.id)
                val finishToken = if (handoffSink == null) ++generation else generation
                val localOnly = isTripLocalOnly(active.id) || onDeviceOnlyProvider() || !cloudTrackSyncProvider()
                if (!localOnly) {
                    flushQueue()
                    if (hasQueuedPointsFor(active.id)) {
                        error("Accepted points are still waiting in the offline queue")
                    }
                    check(finishToken == generation && trip?.id == active.id)
                    check(cloudTrackSyncProvider() && !onDeviceOnlyProvider() && !isTripLocalOnly(active.id))
                    if (commitSplit == null) api.stopRecording(active.id)
                } else {
                    persistLocalTrack(active.id, localOnly = true)
                }
                commitSplit?.invoke(localOnly)
                check(finishToken == generation && trip?.id == active.id)
                localTrackStore.markFinished(active.id, Instant.fromEpochMilliseconds(splitAtMs ?: nowMs()).toString(), nowMs())
                withContext(NonCancellable) {
                    if (finishToken == generation) {
                        lastFinishReason = reason
                        stateMachine.completeFinish(nowMs())
                        LiveActivityBridge.end()
                        clear()
                    }
                }
            } catch (e: Exception) {
                if (trip?.id == active.id) {
                    stateMachine.pause("FINISH_DEFERRED", nowMs())
                    syncStateFields()
                }
                throw e
            } finally {
                if (handoffSink != null) {
                    handoffSink = null
                    if (generation == originalGeneration && trip?.id == active.id) recorder.stop()
                }
            }
        }
    }

    internal fun replayLandingFixes(destination: String, fixes: List<DeviceLocationSample?>, strings: UiStrings) {
        if (!running || trip?.id != destination || !acceptingSamples) return
        val token = generation
        for (fix in fixes) {
            if (generation != token || !acceptingSamples) return
            if (fix == null) markDiscontinuity(destination) else handleSample(destination, token, fix, strings)
        }
    }

    fun applyWatchCommand(envelope: WatchCommandEnvelope, connected: Boolean): WatchCommandResult {
        val res = watchSession.applyCommand(envelope, nowMs(), connected, stateMachine)
        if (res is WatchCommandResult.Applied) {
            if (stateMachine.intent != AutopilotIntent.RECORDING) trip?.id?.let { markDiscontinuity(it) }
            running = stateMachine.intent == AutopilotIntent.RECORDING
            acceptingSamples = running
            syncStateFields()
            publishCompanionState()
        }
        return res
    }

    fun replaceLiveSegments(updated: List<AutopilotSegment>) {
        liveSegments = updated
        trip?.id?.let { persistLocalTrack(it, it in localOnlyTripIds) }
        publishCompanionState()
    }

    fun clear() {
        handoffSink = null
        acceptingSamples = false
        generation++
        running = false
        waitingForFix = false
        hasReceivedFix = false
        recorder.stop()
        trip = null
        nextSequence = 0L
        queuedDropTripId = null
        sessionStartedMs = 0L
        rollingSamples.clear()
        archivedSegments = emptyList()
        archivedSampleCount = 0L
        currentSamples = emptyList()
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

    /** Durable local track snapshot (ALL chunks, full resolution) for reload/export without touching cloud storage. */
    fun loadLocalTrack(tripId: String): Pair<List<AutopilotSample>, List<AutopilotSegment>> {
        val allDurable = localTrackStore.loadAllSamples(tripId)
        val segs = if (trip?.id == tripId && liveSegments.isNotEmpty()) liveSegments else localTrackStore.loadSegments(tripId)
        if (allDurable.isNotEmpty() || segs.isNotEmpty()) return allDurable to segs
        return if (trip?.id == tripId) currentSamples to liveSegments else emptyList<AutopilotSample>() to emptyList()
    }

    private fun handleStorageFailure(seq: Long, strings: UiStrings) {
        trip?.id?.let { markDiscontinuity(it) }
        acceptingSamples = false
        generation++
        running = false
        waitingForFix = false
        recorder.stop()
        nextSequence = seq
        lastFinishReason = FinishReason.STORAGE_FAILURE
        message = strings.text(UiTextWorld.GPS_QUEUE_WAITING)
        stateMachine.pause("LOCAL_STORAGE_FAILED", nowMs())
        syncStateFields()
    }

    private fun recomputeSegments(tripId: String) {
        val resolver = contextResolverProvider()
        val hints = rollingSamples.associate { s -> s.sampleId to resolver.resolve(s, rollingSamples) }
        val tailSegments = classifier.segment(tripId, rollingSamples, hints)
        val protectedSegments = liveSegments.filter { it.isPrivate || it.manualOverride }
        liveSegments = mergeSegmentLists(protectedSegments, mergeSegmentLists(archivedSegments, tailSegments))
        if (localStorage != null) {
            localTrackStore.saveSegments(tripId, liveSegments)
        }
    }

    private fun mergeSegmentLists(
        archived: List<AutopilotSegment>,
        tail: List<AutopilotSegment>
    ): List<AutopilotSegment> {
        if (archived.isEmpty()) return tail
        if (tail.isEmpty()) return archived
        val seenIds = archived.mapTo(mutableSetOf()) { it.id }
        return archived + tail.filterNot { it.id in seenIds }
    }

    private fun persistLocalTrack(tripId: String, localOnly: Boolean) {
        if (localStorage == null) return
        val cur = trip ?: RoadTripDto(
            id = tripId,
            activityId = "local-act-$tripId",
            title = "Local recording",
            captureMode = "GPS_RECORDING",
            status = "RECORDING",
            rowVersion = 1L,
            createdAt = Instant.fromEpochMilliseconds(nowMs()).toString()
        )
        localTrackStore.ensureTripRegistered(cur, localOnly, nowMs())
        if (localOnly) localTrackStore.markLocalOnly(tripId, nowMs())
        localTrackStore.saveSegments(tripId, liveSegments)
    }

    private fun markTripLocalOnly(tripId: String) {
        if (localOnlyTripIds.add(tripId)) {
            localStorage?.putString(localOnlyKey, json.encodeToString(LocalOnlyTripSet(localOnlyTripIds.toSet())))
        }
    }

    private fun loadLocalOnlyTrips() {
        val raw = localStorage?.getStringOrNull(localOnlyKey) ?: return
        runCatching { json.decodeFromString<LocalOnlyTripSet>(raw).tripIds }
            .getOrNull()
            ?.let { localOnlyTripIds.addAll(it) }
    }

    private fun parseSampleEpochMillis(recordedAt: String): Long =
        runCatching { Instant.parse(recordedAt).toEpochMilliseconds() }.getOrElse { nowMs() }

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

    private fun nowMs(): Long = clockMs()

    companion object {
        private const val MAX_IN_MEMORY_SAMPLES = 2_000
        private const val ROLLING_TRIM_CHUNK = 500
    }
}
