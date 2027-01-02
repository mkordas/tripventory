package io.tripventory.shared.telemetry

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Outcome of a single best-effort, non-retried funnel increment attempt. */
enum class FunnelSendOutcome {
    /** Server accepted the increment (204). */
    ACCEPTED,
    /** Server disabled ingestion (404) or rate-limited (429); disables further sends for the current run. */
    DISABLED_OR_RATE_LIMITED,
    /** Dropped due to timeout, offline state, server error, or cancellation; never retried. */
    DROPPED,
}

/** Dedicated first-party no-credentials transport for single anonymous funnel increments. */
fun interface FunnelTransport {
    suspend fun send(event: FunnelEvent): FunnelSendOutcome
}

/** No-op transport used when telemetry is disabled or in isolated UI previews. */
object NoOpFunnelTransport : FunnelTransport {
    override suspend fun send(event: FunnelEvent): FunnelSendOutcome = FunnelSendOutcome.DROPPED
}

/**
 * Client-side capability configuration. Default is OFF (every switch is false).
 * Production capability cannot be enabled before TV-718 approval.
 */
data class FunnelCapability(
    val enabled: Boolean = false,
    val shareEventEnabled: Boolean = false,
    val founderEventEnabled: Boolean = false,
)

/**
 * Pure Kotlin controller enforcing the TV-716/TV-717 anonymous funnel contract:
 * - Default off; requires both client capability and explicit local opt-in consent.
 * - Zero persistent queue, zero offline backfill, zero automatic retries.
 * - Serializes consent withdrawal and account switching against in-flight dispatches via an epoch guard and job cancellation.
 * - Bounded in-flight concurrency; saturation drops counts without affecting product flows.
 * - In-memory per-flow and per-attempt transition guards (never persisted or transmitted).
 */
class FunnelTelemetryController(
    val capability: FunnelCapability = FunnelCapability(),
    private val consentStore: FunnelConsentStore,
    private val transport: FunnelTransport,
    private val scope: CoroutineScope,
    private val isEligibleEnvironment: Boolean = true,
    private val maxInFlight: Int = DEFAULT_MAX_IN_FLIGHT,
) {
    private val _consentState = MutableStateFlow(
        runCatching {
            val saved = consentStore.load()
            // A stale local opt-in may survive a failed withdrawal, account boundary,
            // or backup restore. Preserve the choice but never resume dispatch from it.
            if (saved.isOptedIn) saved.copy(reconfirmationRequired = true) else saved
        }.getOrElse {
            FunnelConsentState.DEFAULT_OFF.copy(storageUnavailable = true)
        },
    )
    val consentState: StateFlow<FunnelConsentState> = _consentState.asStateFlow()

    // The only worker-thread mutation: acquire an independent fence before UI cleanup.
    // Overlapping expiry/sign-out/erasure must not reopen dispatch when just one finishes.
    private data class AccountBoundaryState(val nextToken: Long = 1L, val pending: Set<Long> = emptySet())
    private val accountBoundaries = MutableStateFlow(AccountBoundaryState())
    private val accountBoundaryPending: Boolean get() = accountBoundaries.value.pending.isNotEmpty()

    private var epoch: Long = 0L
    private var disabledForRun: Boolean = false
    private val inFlightJobs: MutableSet<Job> = mutableSetOf()

    // Ephemeral in-memory transition guards (never persisted or transmitted).
    private var onboardingFlowActive: Boolean = false
    private var onboardingDismissed: Boolean = false
    private var onboardingShownEmitted: Boolean = false
    private var onboardingFirstFlightEmitted: Boolean = false
    private var onboardingFirstCountryEmitted: Boolean = false
    private var onboardingCompletedEmitted: Boolean = false
    private var onboardingActualFactConfirmed: Boolean = false

    private var nextImportAttemptId: Long = 1L
    private val activeImportAttempts: MutableMap<Long, ImportAttemptState> = mutableMapOf()
    private var activeFeatureSurface: FunnelEvent? = null

    private data class ImportAttemptState(
        var previewShown: Boolean = false,
        var committed: Boolean = false,
        var abandoned: Boolean = false,
    )

    val isSendingActive: Boolean
        get() = !accountBoundaryPending && capability.enabled && isEligibleEnvironment && !disabledForRun && _consentState.value.isOptedIn

    /** Explicit opt-in from Settings or onboarding choice. Never backfills earlier events. */
    fun optIn() {
        if (accountBoundaryPending) return
        val next = FunnelConsentState(FUNNEL_CONSENT_SCHEMA_VERSION, FunnelConsentChoice.OPTED_IN)
        if (runCatching { consentStore.save(next) }.isSuccess) {
            _consentState.value = next
        } else {
            // A failed opt-in is never consent, even if a stale opted-in value existed.
            _consentState.value = FunnelConsentState.DEFAULT_OFF.copy(storageUnavailable = true)
            cancelInFlightAndBumpEpoch()
            clearEphemeralGuards()
            activeFeatureSurface = null
            runCatching { consentStore.clear() }
        }
    }

    /** Explicit decline/dismiss from onboarding. Proceeds identically without emitting any event. */
    fun decline() {
        val next = FunnelConsentState(FUNNEL_CONSENT_SCHEMA_VERSION, FunnelConsentChoice.DECLINED)
        // Withdraw before touching fallible storage. A failed write must never leave dispatch enabled.
        _consentState.value = next
        cancelInFlightAndBumpEpoch()
        clearEphemeralGuards()
        onboardingDismissed = true
        activeFeatureSurface = null
        if (runCatching { consentStore.save(next) }.isFailure) {
            // Remove stale opt-in if the store rejects the replacement. If neither operation
            // succeeds, the session remains off and Settings explicitly reports the failure.
            runCatching { consentStore.clear() }
            _consentState.value = next.copy(storageUnavailable = true)
        }
    }

    /** Immediate consent withdrawal from Settings: cancels in-flight sends, drops pending work, stops future dispatch. */
    fun withdrawConsent() {
        decline()
    }

    /**
     * Resets local consent choice and ephemeral state on sign-out, account erasure, or account switch so the next
     * account requires its own explicit choice and never inherits consent.
     */
    fun fenceAccountBoundary(): Long {
        while (true) {
            val current = accountBoundaries.value
            val token = current.nextToken
            val next = AccountBoundaryState(token + 1L, current.pending + token)
            if (accountBoundaries.compareAndSet(current, next)) return token
        }
    }

    /** UI dispatcher only; close consent immediately and keep the fence through suspended cleanup. */
    fun beginAccountBoundary(): Long = fenceAccountBoundary().also { clearAccountConsent() }

    /** UI dispatcher only; idempotent and cannot release an independently acquired fence. */
    fun completeAccountBoundary(token: Long) {
        if (token !in accountBoundaries.value.pending) return
        clearAccountConsent()
        while (true) {
            val current = accountBoundaries.value
            if (token !in current.pending) return
            if (accountBoundaries.compareAndSet(current, current.copy(pending = current.pending - token))) return
        }
    }

    /** Use for a suspended sign-out or erasure; a caller may acquire the fence before launching the job. */
    suspend fun <T> withAccountBoundary(token: Long = beginAccountBoundary(), action: suspend () -> T): T =
        try {
            action()
        } finally {
            completeAccountBoundary(token)
        }

    fun resetForAccountBoundary() {
        completeAccountBoundary(beginAccountBoundary())
    }

    private fun clearAccountConsent() {
        _consentState.value = FunnelConsentState.DEFAULT_OFF
        cancelInFlightAndBumpEpoch()
        clearEphemeralGuards()
        activeFeatureSurface = null
        if (runCatching { consentStore.clear() }.isFailure) {
            // Best-effort overwrite prevents a stale opt-in being inherited after restart.
            runCatching {
                consentStore.save(FunnelConsentState(choice = FunnelConsentChoice.DECLINED))
            }
            _consentState.value = FunnelConsentState.DEFAULT_OFF.copy(storageUnavailable = true)
        }
    }

    /** First actual source chooser presentation during a first-run flow (never a returning-user atlas visit). */
    fun onOnboardingSourceChooserShown(isFirstRunFlow: Boolean, isDemoOrPublicShare: Boolean = false) {
        if (!isFirstRunFlow || isDemoOrPublicShare || onboardingDismissed || onboardingCompletedEmitted) return
        onboardingFlowActive = true
        if (onboardingShownEmitted) return
        // Mark the presentation once even if consent has not yet been granted.
        onboardingShownEmitted = true
        if (isSendingActive) dispatch(FunnelEvent.ONBOARDING_SHOWN)
    }

    /** Explicitly leaving the optional chooser is not a completed atlas. */
    fun onOnboardingDismissed() {
        onboardingFlowActive = false
        onboardingDismissed = true
    }

    /** First successfully committed, confirmed actual flight during the active onboarding flow. */
    fun onOnboardingFirstFlightCommitted(
        isPlanned: Boolean = false,
        isDuplicateOnly: Boolean = false,
        isDemo: Boolean = false,
    ) {
        if (!onboardingFlowActive || isPlanned || isDuplicateOnly || isDemo) return
        if (isSendingActive) onboardingActualFactConfirmed = true
        if (onboardingFirstFlightEmitted) return
        onboardingFirstFlightEmitted = true
        dispatch(FunnelEvent.ONBOARDING_FIRST_FLIGHT_ADDED)
    }

    /** Capture only an already eligible, active onboarding flow before a durable user action. */
    fun captureOnboardingFactEpoch(): Long? = epoch.takeIf { onboardingFlowActive && isSendingActive }

    /** A delayed save must not report a fact under a different account or newly granted consent. */
    fun onManualCountryCommitSucceeded(capturedEpoch: Long?, manualMarkingOptedIn: Boolean, newlyMarked: Boolean) {
        if (capturedEpoch == null || capturedEpoch != epoch || !isSendingActive || !newlyMarked) return
        onOnboardingFirstCountryMarked(manualMarkingOptedIn = manualMarkingOptedIn)
    }

    /** Only an acknowledgement of a newly created actual flight from this foreground save counts. */
    fun onManualFlightCommitSucceeded(capturedEpoch: Long?, newlyCreatedActual: Boolean) {
        if (capturedEpoch == null || capturedEpoch != epoch || !isSendingActive || !newlyCreatedActual) return
        onOnboardingFirstFlightCommitted()
    }

    /** First successful explicit actual manual country mark in onboarding, respecting manual-marking opt-in. */
    fun onOnboardingFirstCountryMarked(
        manualMarkingOptedIn: Boolean,
        isInferred: Boolean = false,
        isDuplicate: Boolean = false,
        isDemo: Boolean = false,
    ) {
        if (!onboardingFlowActive || !manualMarkingOptedIn || isInferred || isDuplicate || isDemo) return
        if (isSendingActive) onboardingActualFactConfirmed = true
        if (onboardingFirstCountryEmitted) return
        onboardingFirstCountryEmitted = true
        dispatch(FunnelEvent.ONBOARDING_FIRST_COUNTRY_MARKED)
    }

    /** Complete only on a visible, freshly loaded personal atlas after a new actual fact in this consent epoch. */
    fun onPersonalAtlasPresented(hasFreshActualFacts: Boolean, isDemo: Boolean = false) {
        if (!onboardingFlowActive || onboardingCompletedEmitted || !isSendingActive) return
        if (!hasFreshActualFacts || !onboardingActualFactConfirmed || isDemo) return
        onboardingCompletedEmitted = true
        onboardingFlowActive = false
        dispatch(FunnelEvent.ONBOARDING_COMPLETED)
    }

    /** Explicit user-initiated CSV/ICS/GPX import attempt (not simply reopening a screen). */
    fun beginImportAttempt(isDemo: Boolean = false): Long {
        val attemptId = nextImportAttemptId++
        if (isDemo) return attemptId
        if (activeImportAttempts.size >= MAX_TRACKED_ATTEMPTS) {
            activeImportAttempts.keys.firstOrNull()?.let(activeImportAttempts::remove)
        }
        activeImportAttempts[attemptId] = ImportAttemptState()
        dispatch(FunnelEvent.IMPORT_STARTED)
        return attemptId
    }

    /** A replaced/disposed attempt is forgotten, not counted as explicit abandonment. */
    fun forgetImportAttempt(attemptId: Long) {
        activeImportAttempts.remove(attemptId)
    }

    /** First actual reviewable staged preview in [attemptId] (no loading/error/empty placeholder). */
    fun onImportPreviewShown(attemptId: Long, hasReviewableRows: Boolean) {
        val attempt = activeImportAttempts[attemptId] ?: return
        if (!hasReviewableRows || attempt.previewShown || attempt.committed || attempt.abandoned) return
        attempt.previewShown = true
        dispatch(FunnelEvent.IMPORT_PREVIEW_SHOWN)
    }

    /** First successful durable commit of at least one accepted new record in [attemptId]. */
    fun onImportCommitSucceeded(attemptId: Long, acceptedNewRecords: Int, confirmedActualFlights: Int = 0, confirmedActualTravelRecords: Int = 0) {
        val attempt = activeImportAttempts[attemptId] ?: return
        if (acceptedNewRecords <= 0 || attempt.committed || attempt.abandoned) return
        attempt.committed = true
        activeImportAttempts.remove(attemptId)
        dispatch(FunnelEvent.IMPORT_COMMIT_SUCCEEDED)
        // The same live attempt may confirm actual flights, never pending/planned rows.
        // Epoch reset clears the attempt before delayed callbacks reach this branch.
        if (confirmedActualFlights in 1..acceptedNewRecords) onOnboardingFirstFlightCommitted()
        // A newly saved, user-confirmed GPX trip or place can complete the atlas without
        // pretending it was a flight or a manually marked country.
        if (confirmedActualTravelRecords in 1..acceptedNewRecords && onboardingFlowActive && isSendingActive) {
            onboardingActualFactConfirmed = true
        }
    }

    /**
     * Explicit user dismissal of a displayed preview before any successful commit.
     * Ignores backgrounding, crash, timeout, auth handoff, retryable failure, or transient navigation.
     */
    fun onImportPreviewAbandoned(attemptId: Long, explicitUserDismissal: Boolean) {
        val attempt = activeImportAttempts[attemptId] ?: return
        if (!explicitUserDismissal || !attempt.previewShown || attempt.committed || attempt.abandoned) return
        attempt.abandoned = true
        activeImportAttempts.remove(attemptId)
        dispatch(FunnelEvent.IMPORT_COMMIT_ABANDONED)
    }

    /** Explicit foreground navigation to a tracked feature surface, once per entry (never recomposition/default tab). */
    fun onFeatureEntered(
        event: FunnelEvent,
        isExplicitUserNavigation: Boolean = true,
        isDemoOrPublicShare: Boolean = false,
    ) {
        if (event.group != FunnelEventGroup.FEATURE || event == FunnelEvent.FEATURE_SHARE_CREATED) return
        if (!isExplicitUserNavigation || isDemoOrPublicShare) return
        if (activeFeatureSurface == event) return
        activeFeatureSurface = event
        dispatch(event)
    }

    /** Clears active feature surface when leaving to Overview or Settings so a later return counts as a new entry. */
    fun onFeatureSurfaceCleared() {
        activeFeatureSurface = null
    }

    /** Disposal of a nested surface must not clear the guard for a newly opened, unrelated feature. */
    fun onFeatureSurfaceLeft(event: FunnelEvent) {
        if (activeFeatureSurface == event) activeFeatureSurface = null
    }

    /** Optional share snapshot creation event; remains disabled unless explicitly approved via [FunnelCapability.shareEventEnabled]. */
    fun onShareSnapshotCreated(isOwnerExplicitCreate: Boolean = true, isDemo: Boolean = false) {
        if (!isOwnerExplicitCreate || isDemo) return
        dispatch(FunnelEvent.FEATURE_SHARE_CREATED)
    }

    /** Direct low-level dispatch for allowed events; checks capability, environment, consent, epoch, and concurrency bounds. */
    internal fun dispatch(event: FunnelEvent): Boolean {
        if (!canSend(event)) return false
        if (inFlightJobs.size >= maxInFlight) return false
        val capturedEpoch = epoch
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                // Re-check consent and epoch immediately before network dispatch.
                if (epoch != capturedEpoch || !canSend(event)) return@launch
                val outcome = try {
                    transport.send(event)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    FunnelSendOutcome.DROPPED
                }
                if (epoch == capturedEpoch && outcome == FunnelSendOutcome.DISABLED_OR_RATE_LIMITED) {
                    disabledForRun = true
                }
            } finally {
                inFlightJobs.remove(job)
            }
        }
        // Register before launch: a Main.immediate or unconfined send can complete synchronously.
        inFlightJobs.add(job)
        if (!job.start()) {
            inFlightJobs.remove(job)
            return false
        }
        return true
    }

    private fun canSend(event: FunnelEvent): Boolean =
        isSendingActive && event.isAllowed(capability.shareEventEnabled, capability.founderEventEnabled)

    private fun cancelInFlightAndBumpEpoch() {
        epoch++
        val snapshot = inFlightJobs.toList()
        inFlightJobs.clear()
        snapshot.forEach { it.cancel() }
    }

    private fun clearEphemeralGuards() {
        onboardingFlowActive = false
        onboardingDismissed = false
        onboardingShownEmitted = false
        onboardingFirstFlightEmitted = false
        onboardingFirstCountryEmitted = false
        onboardingCompletedEmitted = false
        onboardingActualFactConfirmed = false
        activeImportAttempts.clear()
    }

    companion object {
        const val DEFAULT_MAX_IN_FLIGHT: Int = 4
        private const val MAX_TRACKED_ATTEMPTS: Int = 16
    }
}
