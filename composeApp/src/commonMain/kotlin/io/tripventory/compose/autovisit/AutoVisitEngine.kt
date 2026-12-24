package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import io.tripventory.shared.explore.autovisit.AutoVisitDetector
import io.tripventory.shared.explore.autovisit.Detection
import io.tripventory.shared.explore.autovisit.GeofencePlan
import io.tripventory.shared.explore.autovisit.GeofencePlanner
import io.tripventory.shared.explore.autovisit.LocationFix
import io.tripventory.shared.explore.autovisit.RearmRegion
import io.tripventory.shared.explore.autovisit.VisitReceipt
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.places.AutoVisitCatalogue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlin.time.Clock

/** [remaining] eligible places near the last fix that could still be detected; a burst with none left can stop. */
data class AutoVisitFixOutcome(val sealed: Int = 0, val suggested: Int = 0, val remaining: Int = 0)

/**
 * One account's automatic visits on this device (TV-822): consent, detection, coordinate-free receipts.
 *
 * - Off until the owner switches it on. Foreground and Travel Mode consent are separate, and each trigger keeps its
 *   own evidence, so samples taken under one consent never complete a visit under another.
 * - Raw samples stay in memory: they are dropped when a session ends, on every consent change and after 15 minutes.
 * - Receipts go through the account's normal offline queue. Natural expiry or a normal stop keeps them;
 *   [revoke] cancels every one that has not been synchronized.
 */
class AutoVisitEngine(
    val accountNamespace: String,
    settings: Settings,
    private val outbox: OfflineOutbox,
    private val context: AutoVisitContextSource,
    private val scope: CoroutineScope,
    private val travelMode: () -> TravelModePlatform? = { null },
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private class Session(val detector: AutoVisitDetector) {
        var here: GeoPoint? = null
        var plan: GeofencePlan? = null
        var lastSampleMs = 0L
    }

    private val mutex = Mutex()
    private val store = AutoVisitStore(settings, accountNamespace)
    private var local = store.load()
    private var edition: AutoVisitCatalogue? = null
    private val sessions = mutableMapOf<AutoVisitTrigger, Session>()
    private var trimJob: Job? = null
    private val incoming = Channel<Pair<AutoVisitSample, AutoVisitTrigger>>(64, BufferOverflow.DROP_OLDEST)

    private val _snapshot = MutableStateFlow(AutoVisitSnapshot().withLocal(local))
    val snapshot: StateFlow<AutoVisitSnapshot> = _snapshot.asStateFlow()

    private val _queuedChanges = MutableStateFlow(0)
    /** Grows whenever this engine queued something to synchronize. */
    val queuedChanges: StateFlow<Int> = _queuedChanges.asStateFlow()

    init {
        scope.launch { for ((sample, trigger) in incoming) process(sample, trigger) }
    }

    // --- Consent -------------------------------------------------------------------------------------------------

    /** Explore while open, and road trips the owner records explicitly. Switching it off keeps finished receipts. */
    suspend fun setForegroundEnabled(enabled: Boolean) = mutex.withLock {
        val current = local.consent
        if ((current?.foreground ?: false) == enabled) return@withLock
        changeConsentLocked((current ?: newEpoch()).copy(foreground = enabled))
    }

    /** Starts Travel Mode, or extends it while it is running. Foreground consent is not changed. */
    suspend fun startTravelMode(duration: TravelModeDuration) {
        mutex.withLock {
            val now = clockMs()
            val current = local.consent ?: newEpoch()
            changeConsentLocked(
                current.copy(
                    backgroundStartedAtMs = current.backgroundStartedAtMs?.takeIf { current.travelModeActive(now) } ?: now,
                    backgroundEndsAtMs = TravelModePolicy.endsAt(now, duration, zone()),
                    untilOff = duration == TravelModeDuration.UNTIL_OFF,
                )
            )
        }
        travelMode()?.requestPermissions()
        applyTravelMode()
    }

    /** A normal stop: monitoring ends now, visits already detected still synchronize. */
    suspend fun stopTravelMode() {
        mutex.withLock {
            val now = clockMs()
            val current = local.consent?.takeIf { it.travelModeActive(now) } ?: return@withLock
            // The server accepts an earlier end for the same revision, so receipts of this epoch stay valid.
            val stopped = current.copy(backgroundEndsAtMs = now, untilOff = false)
            endSessionsLocked()
            withdrawLocked(local.copy(consent = stopped, unqueuedChange = AutoVisitMutations.consent(outbox.newClientMutationId(), stopped, now)))
        }
        applyTravelMode()
    }

    /** Withdraws consent: detection stops and every unsynchronized automatic receipt is cancelled. */
    suspend fun revoke() {
        mutex.withLock {
            endSessionsLocked()
            val now = clockMs()
            // Receipts are cancelled even when another device already displaced this consent.
            val withdrawal = local.consent?.let { AutoVisitMutations.consent(outbox.newClientMutationId(), it, now, revoked = true) }
            withdrawLocked(
                local.copy(
                    consent = null, needsRenewal = false, suggestions = emptyList(),
                    unqueuedChange = withdrawal ?: local.unqueuedChange, cancelReceipts = true,
                )
            )
        }
        applyTravelMode()
    }

    /** Off first, then the queue: a full or unreadable queue must not keep detection running. */
    private suspend fun withdrawLocked(next: AutoVisitLocalState) {
        persistLocked(next)
        runCatching { queueWithdrawalLocked() } // Retried by [resume] and before any new consent.
    }

    private suspend fun queueWithdrawalLocked() {
        val change = local.unqueuedChange
        val cancel = local.cancelReceipts
        if (change == null && !cancel) return
        outbox.replaceMatching(listOfNotNull(change), overLimit = true) { cancel && AutoVisitMutations.receiptOf(it) != null }
        persistLocked(local.copy(unqueuedChange = null, cancelReceipts = false))
        queuedLocked()
    }

    private fun newEpoch() = AutoVisitConsent(epochId = outbox.newClientMutationId(), revision = 0)

    private suspend fun changeConsentLocked(next: AutoVisitConsent) {
        queueWithdrawalLocked()
        val now = clockMs()
        val registered = next.copy(revision = maxOf(local.lastRevision + 1, now))
        // Queue first: a consent that could not be stored for the server must not enable detection.
        outbox.replaceMatching(listOf(AutoVisitMutations.consent(outbox.newClientMutationId(), registered, now))) { false }
        persistLocked(local.copy(consent = registered, lastRevision = registered.revision, needsRenewal = false))
        endSessionsLocked()
        queuedLocked()
    }

    // --- Lifecycle ----------------------------------------------------------------------------------------------

    /** On start, on return to the app and after a restart: drops receipts too old to award and re-plans monitoring. */
    suspend fun resume() {
        mutex.withLock {
            val oldest = clockMs() - MAX_RECEIPT_AGE_MS
            // An unreadable queue is reported where it is edited; monitoring must still follow the consent.
            runCatching {
                queueWithdrawalLocked()
                val dropped = outbox.replaceMatching(emptyList()) {
                    it.createdAtEpochMillis < oldest && AutoVisitMutations.receiptOf(it) != null
                }
                if (dropped.isNotEmpty()) queuedLocked()
            }
        }
        applyTravelMode()
    }

    fun requestResume() {
        scope.launch { resume() }
    }

    private val applyMutex = Mutex()

    /** Serialized, so two quick changes always leave the platform with the later consent. */
    private suspend fun applyTravelMode() = applyMutex.withLock {
        if (!scope.isActive) return@withLock
        val active = mutex.withLock {
            val consent = local.consent?.takeIf { it.travelModeActive(clockMs()) }
            val status = when {
                consent == null -> TravelModeStatus.OFF
                travelMode() == null -> TravelModeStatus.UNSUPPORTED
                else -> TravelModeStatus.ACTIVE
            }
            _snapshot.update { it.copy(travelMode = status) }
            consent
        }
        travelMode()?.apply(active)
    }

    /** The platform reports what actually happened; a late report cannot revive a mode that has ended. */
    suspend fun reportTravelMode(status: TravelModeStatus) = mutex.withLock {
        val active = local.consent?.travelModeActive(clockMs()) == true
        _snapshot.update { it.copy(travelMode = if (active) status else TravelModeStatus.OFF) }
        val refused = status == TravelModeStatus.BACKGROUND_START_DENIED
        val next = local.copy(monitoring = if (refused) local.monitoring else status, startRefused = refused)
        if (active && next != local) persistLocked(next)
    }

    /** What the visible status should say, also in a process that was just started by a wakeup. */
    suspend fun shownStatus(): TravelModeStatus = mutex.withLock {
        if (local.startRefused) TravelModeStatus.BACKGROUND_START_DENIED else local.monitoring
    }

    /** After a successful start: the status that an earlier refusal had replaced, or null when none was shown. */
    suspend fun statusBeforeRefusal(): TravelModeStatus? = mutex.withLock { local.monitoring.takeIf { local.startRefused } }

    /** Sign-out or account switch: monitoring and evidence stop, the account's own queue and consent stay with it. */
    fun release() {
        travelMode()?.apply(null)
        incoming.close()
        scope.cancel()
    }

    /** Account erasure: nothing about automatic visits stays on this device. */
    suspend fun erase() {
        try {
            mutex.withLock {
                endSessionsLocked()
                store.clear()
                local = AutoVisitLocalState()
                _snapshot.value = AutoVisitSnapshot()
                outbox.replaceMatching(emptyList(), drop = ::isAutomatic)
            }
        } finally {
            travelMode()?.apply(null)
        }
    }

    // --- Detection ----------------------------------------------------------------------------------------------

    /** Queues a live sample in arrival order; use [process] where the caller needs the outcome. */
    fun offer(sample: AutoVisitSample, trigger: AutoVisitTrigger) {
        incoming.trySend(sample to trigger)
    }

    suspend fun process(sample: AutoVisitSample, trigger: AutoVisitTrigger): AutoVisitFixOutcome = mutex.withLock {
        val now = clockMs()
        val consent = local.consent
        if (!scope.isActive || consent == null || !consent.permits(trigger, now) || !consent.permits(trigger, sample.sampleEpochMs)) {
            sessions.remove(trigger)?.detector?.reset()
            return@withLock AutoVisitFixOutcome()
        }
        val session = sessions[trigger] ?: openSessionLocked(trigger) ?: return@withLock AutoVisitFixOutcome()
        val ready = edition ?: return@withLock AutoVisitFixOutcome()
        session.lastSampleMs = now
        scheduleTrimLocked()

        val point = GeoPoint(sample.latitude, sample.longitude)
        val candidates = if (point.isValid && sample.accuracyM.isFinite()) {
            candidatesLocked(session, ready, point, sample.accuracyM)
        } else emptySet()
        val detections = session.detector.onFix(
            LocationFix(
                point = point,
                sampleEpochMs = sample.sampleEpochMs,
                accuracyM = sample.accuracyM,
                speedMps = sample.speedMps,
                receivedEpochMs = sample.receivedEpochMs,
                isMock = sample.isMock,
                candidatePlaceIds = candidates,
            )
        )
        var sealed = 0
        var suggested = 0
        for (detection in detections) when (detection) {
            is Detection.Visit -> if (sealLocked(detection.receipt, ready, consent, trigger, now)) sealed++
            is Detection.Suggest -> if (suggestLocked(detection.placeId, now)) suggested++
        }
        if (sealed > 0) updateDetectorsLocked(context.exploreState())
        val done = local.suppressedPlaceIds + local.suggestions.map { it.placeId }
        AutoVisitFixOutcome(sealed, suggested, candidates.count { it !in done && !been.project(it).isBeen })
    }

    private var been = ExploreState()

    private suspend fun openSessionLocked(trigger: AutoVisitTrigger): Session? {
        val current = context.catalogue()
        if (current?.profileBundleVersion != edition?.profileBundleVersion || current?.catalogue?.version != edition?.catalogue?.version) {
            // Evidence gathered against another edition cannot be sealed under this one.
            endSessionsLocked()
            edition = current
        }
        val ready = current ?: return null
        val session = Session(AutoVisitDetector(ready.catalogue::visitProfile))
        sessions[trigger] = session
        updateDetectorsLocked(context.exploreState())
        return session
    }

    private fun updateDetectorsLocked(state: ExploreState) {
        been = state
        sessions.values.forEach { it.detector.updateContext(state, local.suppressedPlaceIds) }
    }

    private fun candidatesLocked(session: Session, ready: AutoVisitCatalogue, point: GeoPoint, accuracyM: Double): Set<String> {
        val planned = session.plan
        val origin = session.here
        val stale = planned == null || origin == null ||
            Geodesic.distanceMeters(origin, point) >= (planned.rearm?.radiusM ?: GeofencePlanner.REARM_AFTER_MOVEMENT_M)
        val plan = if (!stale) planned!! else {
            // Planned without history: a place already visited must still count as an overlap, never vanish from one.
            GeofencePlanner.plan(point, ready.catalogue.index, ExploreState(), GeofencePlanner.MAX_GEOFENCES, ready.catalogue::visitProfile)
                .also { session.plan = it; session.here = point }
        }
        return plan.geofences
            .filter { Geodesic.distanceMeters(it.center, point) <= it.radiusM + accuracyM }
            .mapTo(linkedSetOf()) { it.placeId }
    }

    private suspend fun sealLocked(
        receipt: VisitReceipt, ready: AutoVisitCatalogue, consent: AutoVisitConsent, trigger: AutoVisitTrigger, now: Long,
    ): Boolean {
        // The history may have changed since the window opened (a manual visit, another trigger's receipt).
        if (context.exploreState().project(receipt.placeId).isBeen) return false
        val queued = outbox.pending().count { AutoVisitMutations.receiptOf(it) != null }
        if (queued >= MAX_QUEUED_RECEIPTS) return false
        val detectionId = outbox.newClientMutationId()
        val mutation = AutoVisitMutations.visit(detectionId, receipt, ready.profileBundleVersion, consent, trigger, zone(), now)
        if (runCatching { outbox.replaceMatching(listOf(mutation)) { false } }.isFailure) return false
        queuedLocked()
        return true
    }

    private fun suggestLocked(placeId: String, now: Long): Boolean {
        if (local.suggestions.any { it.placeId == placeId }) return false
        val suggestion = AutoVisitSuggestion(outbox.newClientMutationId(), placeId, now)
        persistLocked(local.copy(suggestions = (local.suggestions + suggestion).takeLast(MAX_SUGGESTIONS)))
        return true
    }

    /** [endSession] for callbacks that cannot suspend. */
    fun closeSession(trigger: AutoVisitTrigger) {
        scope.launch { endSession(trigger) }
    }

    /** Drops the evidence of one trigger, for example when Explore closes or a burst ends. */
    suspend fun endSession(trigger: AutoVisitTrigger): Unit = mutex.withLock {
        sessions.remove(trigger)?.detector?.reset()
    }

    private fun endSessionsLocked() {
        sessions.values.forEach { it.detector.reset() }
        sessions.clear()
    }

    /** Raw positions must not outlive 15 minutes even when no further sample arrives to replace them. */
    private fun scheduleTrimLocked() {
        if (trimJob?.isActive == true) return
        trimJob = scope.launch {
            while (true) {
                delay(TRIM_INTERVAL_MS)
                val done = mutex.withLock {
                    val limit = clockMs() - AutoVisitDetector.RAW_SAMPLE_WINDOW_MS
                    sessions.entries.removeAll { (_, session) ->
                        (session.lastSampleMs < limit).also { if (it) session.detector.reset() }
                    }
                    sessions.isEmpty()
                }
                if (done) break
            }
        }
    }

    // --- Travel Mode planning -----------------------------------------------------------------------------------

    /**
     * Regions worth waking up for near [latitude], [longitude]: unvisited places with a reviewed profile. Open Wants
     * alone and places with an open suggestion are left out, because a wakeup there could not lead to anything new.
     * Null when Travel Mode is not active.
     */
    suspend fun planTravelMode(latitude: Double, longitude: Double): TravelModePlan? = mutex.withLock {
        if (!scope.isActive || local.consent?.travelModeActive(clockMs()) != true) return@withLock null
        val ready = context.catalogue() ?: return@withLock null
        val history = context.exploreState()
        val withoutWants = ExploreState(footprintBeenIds = history.footprintBeenIds, evidencesByPlace = history.evidencesByPlace)
        val skip = local.suppressedPlaceIds + local.suggestions.map { it.placeId }
        GeofencePlanner.plan(
            here = GeoPoint(latitude, longitude),
            index = ready.catalogue.index,
            state = if (skip.isEmpty()) withoutWants else withoutWants.copy(footprintBeenIds = withoutWants.footprintBeenIds + skip),
            limit = TravelModePolicy.MAX_REGIONS,
            profiles = ready.catalogue::visitProfile,
            maxRearmMovementM = GeofencePlanner.MAX_REARM_RADIUS_M,
        ).let { plan ->
            // Far from every profiled place: one wide region still notices arrival in another part of the world.
            if (plan.geofences.isNotEmpty() || ready.catalogue.visitProfiles.isEmpty() || !GeoPoint(latitude, longitude).isValid) plan
            else plan.copy(
                rearm = RearmRegion(GeoPoint(latitude, longitude), GeofencePlanner.MAX_REARM_RADIUS_M, GeofencePlanner.MAX_REARM_RADIUS_M)
            )
        }.let { plan ->
            TravelModePlan(
                regions = plan.geofences.map { TravelModeRegion(it.center.lat, it.center.lon, it.radiusM) },
                rearm = plan.rearm?.let { TravelModeRegion(it.center.lat, it.center.lon, it.radiusM) },
            )
        }
    }

    private var burstRunsUntilMs = 0L

    /** Loads the edition early, so a short wakeup can spend its time on the position. */
    suspend fun warmUp() {
        mutex.withLock { context.catalogue() }
    }

    /** The burst ended or could not start; the next region hint may start another one. */
    suspend fun endBurst() {
        mutex.withLock { burstRunsUntilMs = 0L }
        endSession(AutoVisitTrigger.GEOFENCE)
    }

    /** A refused start waits briefly for its one retry; after that another region hint may try. */
    suspend fun holdBurstForRetry() = mutex.withLock { burstRunsUntilMs = clockMs() + TravelModePolicy.BURST_RETRY_MS }

    /** Never shortens the reservation of a burst that is already running. */
    suspend fun holdBurst(untilMs: Long) = mutex.withLock { burstRunsUntilMs = maxOf(burstRunsUntilMs, untilMs) }

    fun closeBurst() {
        scope.launch { endBurst() }
    }

    /** When a burst may start now, records it against the hourly budget and returns its latest end. */
    suspend fun tryStartBurst(): Long? = mutex.withLock {
        val now = clockMs()
        val consent = local.consent
        // Overlapping regions report together: one burst covers them all and costs one slot.
        if (now < burstRunsUntilMs) return@withLock null
        if (!scope.isActive || consent == null || !TravelModePolicy.mayStartBurst(consent, local.burstStartsMs, now)) return@withLock null
        persistLocked(local.copy(burstStartsMs = (local.burstStartsMs + now).takeLast(TravelModePolicy.MAX_BURSTS_PER_HOUR)))
        TravelModePolicy.burstEndsAt(consent, now).also { burstRunsUntilMs = it }
    }

    // --- Suggestions and suppression ----------------------------------------------------------------------------

    /** Dismissing a suggestion suppresses that place on this device until [resetSuppression]. */
    suspend fun dismissSuggestion(id: String) = mutex.withLock {
        val suggestion = local.suggestions.firstOrNull { it.id == id } ?: return@withLock
        persistLocked(
            local.copy(
                suggestions = local.suggestions - suggestion,
                suppressedPlaceIds = local.suppressedPlaceIds + suggestion.placeId,
            )
        )
        updateDetectorsLocked(been)
    }

    suspend fun resetSuppression(placeId: String) = mutex.withLock {
        persistLocked(local.copy(suppressedPlaceIds = local.suppressedPlaceIds - placeId))
        updateDetectorsLocked(been)
    }

    // --- Synchronization results --------------------------------------------------------------------------------

    /** Announces the first acceptance of a receipt; a replayed response for the same detection is ignored. */
    suspend fun onMutationApplied(mutation: PendingMutation, responseBody: String): Unit = mutex.withLock {
        val receipt = AutoVisitMutations.receiptOf(mutation) ?: return@withLock
        val detectionId = receipt.autoVisitReceipt.detectionId
        if (detectionId in local.announcedDetectionIds) return@withLock
        val visit = AutoVisitMutations.applied(responseBody) ?: return@withLock
        val arrival = AutoVisitArrival(
            detectionId = detectionId,
            visitId = visit.id ?: return@withLock,
            activityId = visit.activityId ?: return@withLock,
            placeId = visit.geoEntityId ?: receipt.geoEntityId,
            localDate = visit.startsOn ?: receipt.startsOn,
        )
        persistLocked(local.copy(announcedDetectionIds = (local.announcedDetectionIds + detectionId).takeLast(MAX_ANNOUNCED)))
        _snapshot.update { it.copy(arrivals = it.arrivals + arrival) }
    }

    suspend fun hasQueuedReceipts(): Boolean = outbox.pending().any { AutoVisitMutations.receiptOf(it) != null }

    /** True for exactly one caller per arrival. */
    fun consumeArrival(detectionId: String): Boolean {
        val before = _snapshot.getAndUpdate { state -> state.copy(arrivals = state.arrivals.filterNot { it.detectionId == detectionId }) }
        return before.arrivals.any { it.detectionId == detectionId }
    }

    /**
     * The server refused queued automatic evidence. A refused receipt simply disappears. A refused consent means
     * another device's newer epoch is in force, so this device stops instead of competing for it.
     */
    suspend fun onMutationDiscarded(mutation: PendingMutation) {
        val stopped = mutex.withLock {
            val refused = AutoVisitMutations.consentOf(mutation) ?: return@withLock false
            val current = local.consent ?: return@withLock false
            if (refused.epochId != current.epochId || refused.epochRevision != current.revision) return@withLock false
            endSessionsLocked()
            persistLocked(local.copy(consent = null, needsRenewal = true))
            true
        }
        if (stopped) applyTravelMode()
    }

    // --- State --------------------------------------------------------------------------------------------------

    private fun isAutomatic(mutation: PendingMutation) =
        AutoVisitMutations.receiptOf(mutation) != null || AutoVisitMutations.consentOf(mutation) != null

    private fun persistLocked(next: AutoVisitLocalState) {
        store.save(next)
        local = next
        _snapshot.update { it.withLocal(next) }
    }

    private fun queuedLocked() {
        _queuedChanges.value++
    }

    private companion object {
        const val MAX_RECEIPT_AGE_MS = 14 * TravelModePolicy.DAY_MS
        const val MAX_QUEUED_RECEIPTS = 200
        const val MAX_SUGGESTIONS = 50
        const val MAX_ANNOUNCED = 200
        const val TRIM_INTERVAL_MS = 60_000L
    }
}

private fun AutoVisitSnapshot.withLocal(local: AutoVisitLocalState) = copy(
    consent = local.consent,
    needsRenewal = local.needsRenewal,
    suggestions = local.suggestions,
    suppressedPlaceIds = local.suppressedPlaceIds,
)
