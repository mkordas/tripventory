package io.tripventory.compose.autovisit

import com.russhwolf.settings.Settings
import io.tripventory.shared.api.HereNowRequestDto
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
import io.tripventory.shared.livemoments.LiveMomentPolicy
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.places.AutoVisitCatalogue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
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
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone
import kotlin.time.Clock
import kotlin.time.Instant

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
    internal val context: AutoVisitContextSource,
    private val scope: CoroutineScope,
    private val travelMode: () -> TravelModePlatform? = { null },
    private val clockMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    private val zone: () -> TimeZone = { TimeZone.currentSystemDefault() },
) {
    private class Session(val detector: AutoVisitDetector, val triggerGeneration: Long, val historyCurrent: () -> Boolean) {
        var here: GeoPoint? = null
        var plan: GeofencePlan? = null
        var lastSampleMs = 0L
    }

    private val mutex = Mutex()
    private val store = AutoVisitStore(settings, accountNamespace)
    /** Asked for but not committed yet. Nothing that was switched off may run, plan or be captured meanwhile. */
    private val requests = MutableStateFlow<List<WithdrawalRequest>>(emptyList())
    // The process may have ended between a request and its commit: then this engine starts with it switched off.
    private var local = store.requests().fold(store.load()) { state, request ->
        state.withdrawn(request.kind, request.atMs, outbox::newClientMutationId)?.let { (next, command) -> state.committing(next, command) } ?: state
    }
    private var edition: AutoVisitCatalogue? = null
    private val sessions = mutableMapOf<AutoVisitTrigger, Session>()
    private var trimJob: Job? = null
    /** Raw queued fixes belong only to the capture generation under which they arrived. */
    private data class QueuedFix(
        val sample: AutoVisitSample, val trigger: AutoVisitTrigger, val generation: Long,
        val triggerGeneration: Long, val captureStillAllowed: () -> Boolean,
    )
    private val captureGeneration = MutableStateFlow(0L)
    private val triggerGenerations = MutableStateFlow<Map<AutoVisitTrigger, Long>>(emptyMap())
    private fun triggerGeneration(trigger: AutoVisitTrigger) = triggerGenerations.value[trigger] ?: 0L
    private fun retireTrigger(trigger: AutoVisitTrigger) {
        triggerGenerations.update { it + (trigger to ((it[trigger] ?: 0L) + 1)) }
    }
    private val incoming = Channel<QueuedFix>(64, BufferOverflow.DROP_OLDEST)

    private val _snapshot = MutableStateFlow(AutoVisitSnapshot().withLocal(local))
    val snapshot: StateFlow<AutoVisitSnapshot> = _snapshot.asStateFlow()

    private val _queuedChanges = MutableStateFlow(0)
    /** Grows whenever this engine queued something to synchronize. */
    val queuedChanges: StateFlow<Int> = _queuedChanges.asStateFlow()

    init {
        scope.launch { for ((sample, trigger, generation, triggerGeneration, allowed) in incoming) process(sample, trigger, generation, triggerGeneration, allowed) }
    }

    // --- Consent -------------------------------------------------------------------------------------------------

    /** Explore while open, and road trips the owner records explicitly. Switching it off keeps finished receipts. */
    suspend fun setForegroundEnabled(enabled: Boolean) {
        if (!enabled) return withdraw(WithdrawalKind.FOREGROUND)
        try {
            mutex.withLock {
                if (local.consent?.foreground == true) return@withLock
                flushSafetyLocked()
                changeConsentLocked((local.consent ?: newEpoch()).copy(foreground = true))
            }
        } finally { withContext(NonCancellable) { applyTravelMode() } }
    }

    /**
     * Takes effect before the lock, which loading the catalogue can hold for longer than a wakeup may run. The commit
     * then runs to its end even when the caller gives up, for example a closed screen.
     */
    private suspend fun withdraw(kind: WithdrawalKind) {
        val request = WithdrawalRequest(kind, clockMs())
        requests.update { it + request }
        runCatching { store.request(kind, request.atMs) }
        kind.triggers.forEach(::retireTrigger)
        _snapshot.update { it.copy(consent = it.consent?.after(listOf(request))) }
        if (WithdrawalKind.FOREGROUND != kind) {
            _snapshot.update { it.copy(travelMode = TravelModeStatus.OFF) }
            if (scope.isActive) travelMode()?.apply(null)
        }
        scope.async(NonCancellable) {
            runCatching {
                try {
                    mutex.withLock { commitLocked(request) }
                } finally {
                    applyTravelMode()
                }
            }
        }.await().getOrThrow()
    }

    private suspend fun commitLocked(request: WithdrawalRequest) {
        // Released: the stored request is finished by the account's next engine. Writing here could undo an erasure.
        if (!scope.isActive) return
        requests.update { it - request }
        val next = local.withdrawn(request.kind, request.atMs, outbox::newClientMutationId)
        // Nothing to switch off, but an earlier withdrawal may still wait for storage and needs its request until then.
        if (next == null) flushSafetyLocked() else commitSafetyLocked(next.first, next.second)
    }

    /** Starts Travel Mode, or extends it while it is running. Foreground consent is not changed. */
    suspend fun startTravelMode(duration: TravelModeDuration) {
        mutex.withLock {
            flushSafetyLocked()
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
    suspend fun stopTravelMode() = withdraw(WithdrawalKind.TRAVEL_MODE)

    /** Withdraws consent immediately, even when the offline queue cannot be written. */
    suspend fun revoke() = withdraw(WithdrawalKind.ALL)

    /** Consent that may be acted on now. */
    private fun consentLocked(): AutoVisitConsent? = local.consent?.takeIf { local.pendingSafety.isEmpty() }?.after(requests.value)

    private fun travelConsentLocked(now: Long): AutoVisitConsent? = consentLocked()?.takeIf { it.travelModeActive(now) }

    /** Assign the stopped state before any fallible disk operation. A pending stop blocks detection and transport. */
    private suspend fun commitSafetyLocked(next: AutoVisitLocalState, command: AutoVisitSafetyCommand) {
        endSessionsLocked()
        burstRunsUntilMs = 0L // The platform ends a running burst with every consent change.
        local = local.committing(next, command)
        _snapshot.update { it.withLocal(local) }
        // Try the independent journal key first. If it fails, the primary write below
        // is still attempted; if both fail the live engine remains disarmed.
        runCatching { store.saveSafety(local) }
        flushSafetyLocked()
    }

    private suspend fun flushSafetyLocked() {
        if (!scope.isActive) return // Released: stored withdrawals belong to the account's next engine.
        undoStartLocked()
        local.recoveryConsent?.let { recoverable ->
            // The damaged safety marker is not authority to restore collection. If the
            // primary still identifies an epoch, revoke it on the server as well.
            val mutation = AutoVisitMutations.consent(outbox.newClientMutationId(), recoverable, clockMs(), revoked = true)
            local = local.copy(consent = null, recoveryConsent = null, safetyVersion = local.safetyVersion + 1,
                pendingSafety = local.pendingSafety + AutoVisitSafetyCommand(mutation, revoke = true))
            _snapshot.update { it.withLocal(local) }
            runCatching { store.saveSafety(local) }
        }
        while (local.pendingSafety.isNotEmpty()) {
            // Persist first, so a process restart retries the exact same id rather than enabling collection.
            store.save(local)
            val command = local.pendingSafety.first()
            val consentMutation = command.mutation
            if (consentMutation == null) {
                outbox.replaceMatching(emptyList()) { mutation ->
                    AutoVisitMutations.receiptOf(mutation) != null ||
                        (command.revoke && AutoVisitMutations.consentOf(mutation)?.revokedAt == null &&
                            AutoVisitMutations.consentOf(mutation) != null)
                }
            } else {
                val epoch = AutoVisitMutations.consentOf(consentMutation)?.epochId
                val needed = outbox.pending().mapNotNull { AutoVisitMutations.receiptOf(it)?.autoVisitReceipt?.consentEpochRevision }.toSet()
                outbox.enqueueAutomaticConsentSafety(
                    mutation = consentMutation,
                    drop = { mutation ->
                        command.revoke && (
                            AutoVisitMutations.receiptOf(mutation) != null ||
                                AutoVisitMutations.consentOf(mutation)?.epochId == epoch
                            )
                    },
                    dropWhenFull = { mutation -> !command.revoke && isSupersededConsent(mutation, epoch, needed) },
                )
            }
            queuedLocked()
            persistLocked(local.copy(pendingSafety = local.pendingSafety.drop(1)))
        }
        store.clearSafety()
        store.clearRequests(except = requests.value.mapTo(mutableSetOf()) { it.kind })
    }

    /** Check the live queue immediately before sending, not an earlier sync snapshot. */
    suspend fun maySendAutomatic(mutation: PendingMutation): Boolean = mutex.withLock {
        scope.isActive && local.pendingSafety.isEmpty() && requests.value.none { it.kind == WithdrawalKind.ALL } &&
            !isUnfinishedStart(mutation) &&
            outbox.pendingById(mutation.clientMutationId) == mutation
    }

    private fun newEpoch() = AutoVisitConsent(epochId = outbox.newClientMutationId(), revision = 0)

    private suspend fun changeConsentLocked(next: AutoVisitConsent) {
        val now = clockMs()
        val registered = next.copy(revision = maxOf(local.lastRevision + 1, now))
        val foregroundStart = when {
            !registered.foreground -> 0L
            local.consent?.foreground != true -> now
            else -> local.foregroundStartedAtMs
        }
        // Noted first, so that a failure or the end of the process at any later point takes the queued consent back.
        persistLocked(local.copy(lastRevision = registered.revision, starting = registered))
        try {
            // Queued before it is stored: a consent the server cannot get must not enable detection.
            outbox.replaceMatching(listOf(AutoVisitMutations.consent(outbox.newClientMutationId(), registered, now))) { false }
            persistLocked(local.copy(consent = registered, starting = null, needsRenewal = false,
                foregroundStartedAtMs = foregroundStart, startRefused = false))
        } catch (failure: Exception) {
            runCatching { undoStartLocked() }
            throw failure
        }
        endSessionsLocked()
        burstRunsUntilMs = 0L
        queuedLocked()
    }

    private fun isUnfinishedStart(mutation: PendingMutation): Boolean {
        val starting = local.starting ?: return false
        return AutoVisitMutations.consentOf(mutation)
            ?.let { it.epochId == starting.epochId && it.epochRevision == starting.revision && it.revokedAt == null } == true
    }

    private suspend fun undoStartLocked() {
        if (local.starting == null) return
        val removed = outbox.replaceMatching(emptyList(), ::isUnfinishedStart)
        // The outbox removal is durable even if saving the local state fails.
        // Signal the queue while holding the mutex so existing visits can proceed.
        if (removed.isNotEmpty()) queuedLocked()
        persistLocked(local.copy(starting = null))
    }

    // --- Lifecycle ----------------------------------------------------------------------------------------------

    /** On start, on return to the app and after a restart: drops receipts too old to award and re-plans monitoring. */
    suspend fun resume() {
        try {
            mutex.withLock {
                flushSafetyLocked()
                val oldest = clockMs() - MAX_RECEIPT_AGE_MS
                val dropped = outbox.replaceMatching(emptyList()) {
                    it.createdAtEpochMillis < oldest && AutoVisitMutations.receiptOf(it) != null
                }
                if (dropped.isNotEmpty()) queuedLocked()
            }
        } finally { withContext(NonCancellable) { applyTravelMode() } }
    }

    /**
     * For lifecycle callbacks. Detection already follows the stored consent when the offline queue cannot be read or
     * written, and the pending withdrawal is retried next time, so the app must not stop because of it.
     */
    suspend fun resumeOrRetryLater() {
        try {
            resume()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
        }
    }

    /**
     * For a wakeup that starts the process: a withdrawal that waited for this start hides the whole consent until it is
     * committed, and must not end what was not switched off. Returns the remaining consent when it could not be
     * committed and is still hidden.
     */
    suspend fun finishWithdrawals(): AutoVisitConsent? {
        if (local.pendingSafety.isEmpty()) return null
        return try {
            mutex.withLock { flushSafetyLocked() }
            null
        } catch (cancelled: CancellationException) {
            throw cancelled // Out of time: nothing is changed on the platform and the next wakeup tries again.
        } catch (_: Exception) {
            local.consent?.after(requests.value)
        }
    }

    fun requestResume() {
        scope.launch { resumeOrRetryLater() }
    }

    private val applyMutex = Mutex()

    /** Serialized, so two quick changes always leave the platform with the later consent. */
    private suspend fun applyTravelMode() = applyMutex.withLock {
        if (!scope.isActive) return@withLock
        val active = mutex.withLock {
            val consent = travelConsentLocked(clockMs())
            val status = when {
                consent == null -> TravelModeStatus.OFF
                travelMode() == null -> TravelModeStatus.UNSUPPORTED
                else -> TravelModeStatus.ACTIVE
            }
            _snapshot.update { it.copy(travelMode = status) }
            consent
        }
        if (scope.isActive) travelMode()?.apply(active) // Released while waiting: the platform may already serve another account.
    }

    /** The platform reports what actually happened; a late report cannot revive a mode that has ended. */
    suspend fun reportTravelMode(status: TravelModeStatus) = mutex.withLock {
        val active = travelConsentLocked(clockMs()) != null
        // Registering the regions again does not prove that a start is allowed now, so a refusal outlives it.
        val next = if (status == TravelModeStatus.BACKGROUND_START_DENIED) local.copy(startRefused = true) else local.copy(monitoring = status)
        if (active && next != local) persistLocked(next)
        _snapshot.update { it.copy(travelMode = if (active) next.shownStatus() else TravelModeStatus.OFF) }
    }

    /** A burst really started: ends an earlier refusal. Returns the status to show again, or null when none was replaced. */
    suspend fun reportStarted(): TravelModeStatus? = mutex.withLock {
        if (!local.startRefused) return@withLock null
        persistLocked(local.copy(startRefused = false))
        local.shownStatus().also { status -> _snapshot.update { it.copy(travelMode = status) } }
    }

    /** What the visible status should say, also in a process that was just started by a wakeup. */
    suspend fun shownStatus(): TravelModeStatus = mutex.withLock { local.shownStatus() }

    /** Sign-out or account switch: monitoring and evidence stop, the account's own queue and consent stay with it. */
    fun release() {
        captureGeneration.update { it + 1 }
        incoming.cancel()
        scope.cancel()
        travelMode()?.apply(null)
    }

    /** Account erasure: nothing about automatic visits stays on this device. */
    suspend fun erase() {
        try {
            mutex.withLock {
                endSessionsLocked()
                // The server erasure has already succeeded. Stop collection and transport
                // immediately, even when local storage or queue cleanup cannot complete.
                val erased = AutoVisitLocalState(
                    safetyVersion = local.safetyVersion + 1,
                    pendingSafety = listOf(AutoVisitSafetyCommand(null, revoke = true)),
                )
                local = erased
                _snapshot.value = AutoVisitSnapshot().withLocal(erased)
                runCatching { store.saveSafety(erased) }
                store.save(erased)
                outbox.replaceMatching(emptyList(), ::isAutomatic)
                store.clear()
                local = AutoVisitLocalState()
                _snapshot.value = AutoVisitSnapshot()
            }
        } finally {
            withContext(NonCancellable) { travelMode()?.apply(null) }
        }
    }

    // --- Detection ----------------------------------------------------------------------------------------------

    /** Queues a live sample in arrival order; use [process] where the caller needs the outcome. */
    private fun withHistoryPermit(captureStillAllowed: () -> Boolean): () -> Boolean {
        val history = context.historyPermit()
        return { captureStillAllowed() && history() }
    }

    fun offer(sample: AutoVisitSample, trigger: AutoVisitTrigger, captureStillAllowed: () -> Boolean = { true }) {
        val allowed = withHistoryPermit(captureStillAllowed)
        if (allowed()) incoming.trySend(QueuedFix(sample, trigger, captureGeneration.value, triggerGeneration(trigger), allowed))
    }

    suspend fun process(sample: AutoVisitSample, trigger: AutoVisitTrigger, captureStillAllowed: () -> Boolean = { true }): AutoVisitFixOutcome =
        process(sample, trigger, captureGeneration.value, triggerGeneration(trigger), withHistoryPermit(captureStillAllowed))

    private suspend fun process(sample: AutoVisitSample, trigger: AutoVisitTrigger, generation: Long, epoch: Long, captureStillAllowed: () -> Boolean): AutoVisitFixOutcome = mutex.withLock {
        if (generation != captureGeneration.value || epoch != triggerGeneration(trigger)) return@withLock AutoVisitFixOutcome()
        if (!captureStillAllowed()) {
            sessions.remove(trigger)?.detector?.reset()
            return@withLock AutoVisitFixOutcome()
        }
        val now = clockMs()
        val consent = consentLocked()
        if (!scope.isActive || consent == null || !consent.permits(trigger, now) || !consent.permits(trigger, sample.sampleEpochMs)) {
            sessions.remove(trigger)?.detector?.reset()
            return@withLock AutoVisitFixOutcome()
        }
        if (trigger != AutoVisitTrigger.GEOFENCE && sample.sampleEpochMs < local.foregroundStartedAtMs) return@withLock AutoVisitFixOutcome()
        discardRetiredSessionLocked(trigger)
        val session = sessions[trigger] ?: openSessionLocked(trigger, epoch) ?: return@withLock AutoVisitFixOutcome()
        val ready = edition ?: return@withLock AutoVisitFixOutcome()
        if (!scope.isActive || epoch != triggerGeneration(trigger) || !captureStillAllowed() || !session.historyCurrent()) {
            sessions.remove(trigger)?.detector?.reset()
            return@withLock AutoVisitFixOutcome()
        }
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
        for (detection in detections) {
            if (epoch != triggerGeneration(trigger) || !captureStillAllowed() || !session.historyCurrent()) {
                sessions.remove(trigger)?.detector?.reset()
                break
            }
            when (detection) {
            is Detection.Visit -> if (sealLocked(detection.receipt, ready, consent, trigger, now) {
                scope.isActive && generation == captureGeneration.value &&
                    epoch == triggerGeneration(trigger) && captureStillAllowed() && session.historyCurrent()
            }) sealed++
            is Detection.Suggest -> if (suggestLocked(detection.placeId, now)) suggested++
            }
        }
        if (sealed > 0) {
            val updated = try { context.exploreState() } catch (_: AutoVisitHistoryUnavailable) { null }
            if (updated != null && session.historyCurrent()) updateDetectorsLocked(updated)
            else sessions.remove(trigger)?.detector?.reset()
        }
        val done = local.suppressedPlaceIds + local.suggestions.map { it.placeId }
        AutoVisitFixOutcome(sealed, suggested, candidates.count { it !in done && !been.project(it).isBeen })
    }

    private var been = ExploreState()

    private suspend fun openSessionLocked(trigger: AutoVisitTrigger, epoch: Long): Session? {
        val historyCurrent = context.historyPermit()
        if (!historyCurrent()) return null
        val current = context.catalogue()
        if (current?.profileBundleVersion != edition?.profileBundleVersion || current?.catalogue?.version != edition?.catalogue?.version) {
            // Evidence gathered against another edition cannot be sealed under this one.
            endSessionsLocked()
            edition = current
        }
        val ready = current ?: return null
        val history = try { context.exploreState() } catch (_: AutoVisitHistoryUnavailable) { return null }
        if (!historyCurrent()) return null
        val session = Session(AutoVisitDetector(ready.catalogue::visitProfile), epoch, historyCurrent)
        sessions[trigger] = session
        updateDetectorsLocked(history)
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
        stillAllowed: () -> Boolean,
    ): Boolean {
        // The history may have changed since the window opened (a manual visit, another trigger's receipt).
        val history = try { context.exploreState() } catch (_: AutoVisitHistoryUnavailable) { return false }
        if (history.project(receipt.placeId).isBeen || !stillAllowed()) return false
        val queued = outbox.pending().count { AutoVisitMutations.receiptOf(it) != null }
        if (queued >= MAX_QUEUED_RECEIPTS || !stillAllowed()) return false
        val detectionId = outbox.newClientMutationId()
        val mutation = AutoVisitMutations.visit(detectionId, receipt, ready.profileBundleVersion, consent, trigger, zone(), now)
        if (!runCatching { outbox.enqueueAutomaticReceiptIfAllowed(mutation, stillAllowed) }.getOrDefault(false)) return false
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
        retireTrigger(trigger)
        scope.launch { mutex.withLock { discardRetiredSessionLocked(trigger) } }
    }

    /** Drops the evidence of one trigger, for example when Explore closes or a burst ends. */
    suspend fun endSession(trigger: AutoVisitTrigger) {
        retireTrigger(trigger)
        mutex.withLock { discardRetiredSessionLocked(trigger) }
    }

    private fun discardRetiredSessionLocked(trigger: AutoVisitTrigger) {
        val session = sessions[trigger]
        if (session?.triggerGeneration != triggerGeneration(trigger) || session?.historyCurrent() == false) {
            sessions.remove(trigger)?.detector?.reset()
        }
    }

    private fun invalidateQueuedFixesLocked() {
        captureGeneration.update { it + 1 }
        while (incoming.tryReceive().isSuccess) { /* Drop raw positions from the previous capture. */ }
    }

    private fun endSessionsLocked() {
        invalidateQueuedFixesLocked()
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
        if (!scope.isActive || travelConsentLocked(clockMs()) == null) return@withLock null
        val historyCurrent = context.historyPermit()
        if (!historyCurrent()) return@withLock null
        val ready = context.catalogue() ?: return@withLock null
        val history = try { context.exploreState() } catch (_: AutoVisitHistoryUnavailable) { return@withLock null }
        if (!historyCurrent()) return@withLock null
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
    suspend fun holdBurstForRetry(stillAllowed: () -> Boolean = { true }) = mutex.withLock {
        if (stillAllowed()) burstRunsUntilMs = clockMs() + TravelModePolicy.BURST_RETRY_MS
    }

    /** Never shortens the reservation of a burst that is already running. */
    suspend fun holdBurst(untilMs: Long, stillAllowed: () -> Boolean = { true }): Boolean = mutex.withLock {
        stillAllowed().also { if (it) burstRunsUntilMs = maxOf(burstRunsUntilMs, untilMs) }
    }

    fun closeBurst() {
        scope.launch { endBurst() }
    }

    /**
     * When a burst may start now, records it against the hourly budget and returns its latest end. [stillAllowed] is
     * checked under the same lock as consent changes, so an old wakeup cannot reserve the burst of a new consent.
     */
    suspend fun tryStartBurst(stillAllowed: () -> Boolean = { true }): Long? = mutex.withLock {
        if (!stillAllowed()) return@withLock null
        val now = clockMs()
        val consent = travelConsentLocked(now)
        // Overlapping regions report together: one burst covers them all and costs one slot.
        if (now < burstRunsUntilMs) return@withLock null
        if (!scope.isActive || consent == null || !TravelModePolicy.mayStartBurst(consent, local.burstStartsMs, now)) return@withLock null
        persistLocked(local.copy(burstStartsMs = (local.burstStartsMs + now).takeLast(TravelModePolicy.MAX_BURSTS_PER_HOUR)))
        TravelModePolicy.burstEndsAt(consent, now).also { burstRunsUntilMs = it }
    }

    // --- Suggestions and suppression ----------------------------------------------------------------------------

    /**
     * Only for an explicit "I'm here now" tap. The server sees the tap time, so the device
     * must check suggestion age here. Never enqueue a suggestion as an automatic receipt.
     */
    internal suspend fun hereNowForSuggestion(id: String): HereNowRequestDto? = mutex.withLock {
        if (!scope.isActive || local.needsRenewal || consentLocked() == null) return@withLock null
        val suggestion = local.suggestions.singleOrNull { it.id == id } ?: return@withLock null
        val now = Instant.fromEpochMilliseconds(clockMs())
        val detected = Instant.fromEpochMilliseconds(suggestion.detectedAtMs)
        if (detected > now || now - detected > LiveMomentPolicy.HERE_NOW_MAX_AGE) return@withLock null
        HereNowRequestDto(
            placeId = suggestion.placeId,
            observedAt = now.toString(),
            deviceZone = zone().id,
            clientMutationId = outbox.newClientMutationId(),
        )
    }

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

    private fun AutoVisitSnapshot.withLocal(local: AutoVisitLocalState) = copy(
        consent = local.consent.takeIf { local.pendingSafety.isEmpty() }?.after(requests.value),
        needsRenewal = local.needsRenewal,
        suggestions = local.suggestions,
        suppressedPlaceIds = local.suppressedPlaceIds,
    )
}
