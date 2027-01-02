package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.MotionArtifact
import io.tripventory.compose.motion.artifacts.MotionArtifactContact
import io.tripventory.compose.motion.artifacts.MotionArtifactException
import io.tripventory.compose.motion.artifacts.MotionArtifactFailure
import io.tripventory.compose.motion.artifacts.MotionArtifactLifecycle
import io.tripventory.compose.motion.artifacts.MotionArtifactPart
import io.tripventory.compose.motion.artifacts.MotionArtifactStore
import io.tripventory.compose.motion.artifacts.artifactFailure
import io.tripventory.compose.wrapped.WrappedMotionStory
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionCanonical
import io.tripventory.shared.domain.motion.MotionScript
import io.tripventory.shared.domain.motion.MotionJobStateMachine
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionProfileResolution
import io.tripventory.shared.domain.motion.MotionProfileResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlin.time.Clock

internal enum class MotionExportFailureReason {
    OFFLINE,
    UNAUTHORIZED,
    STALE_FACTS,
    STALE_RULES,
    SUPERSEDED,
    INVALID_MANIFEST,
    QUOTA_EXCEEDED,
    STORAGE_UNAVAILABLE,
    UNSUPPORTED_PROFILE,
    LEGACY_CHOICE_REQUIRED,
    ENCODE_FAILED,
    SHARE_FAILED,
}

internal sealed interface WrappedMotionExportJobPhase {
    data object Idle : WrappedMotionExportJobPhase
    data object Authorizing : WrappedMotionExportJobPhase
    data class Rendering(val progress: MotionLocalExportProgress) : WrappedMotionExportJobPhase
    data class Ready(
        val artifactId: String,
        val expiresAtMs: Long,
        val videoBytes: Long,
        val manifestHash: String,
        val projectId: String,
        val revision: Int,
        val fileName: String,
        val legacyResampled: Boolean,
    ) : WrappedMotionExportJobPhase
    data object Cancelled : WrappedMotionExportJobPhase
    data class Failed(val reason: MotionExportFailureReason, val retryable: Boolean) : WrappedMotionExportJobPhase
    data object Evicted : WrappedMotionExportJobPhase
    data object Offline : WrappedMotionExportJobPhase
    data class Unsupported(val reason: MotionExportUnavailableReason) : WrappedMotionExportJobPhase
}

internal data class WrappedMotionExportUiState(
    /** Only for a server-authorized owner on a supported target. Mobile also requires qualification and clearance. */
    val visible: Boolean = false,
    val ownerAccess: MotionOwnerAccessResult = MotionOwnerAccessResult.Denied,
    val capability: MotionLocalEncoderCapability,
    val profile: MotionOutputProfile = MotionOutputProfile.NATIVE_STORY_9_16,
    val resourceEstimate: MotionResourceEstimate = MotionResourceEstimate.forProfile(
        MotionOutputProfile.NATIVE_STORY_9_16,
        MotionOutputProfile.NATIVE_MIN_FRAMES,
    ),
    val needsLegacyResampleChoice: Boolean = false,
    val legacyResampleAccepted: Boolean = false,
    val phase: WrappedMotionExportJobPhase = WrappedMotionExportJobPhase.Idle,
    val retryAttempts: Int = 0,
    val renderBusy: Boolean = false,
    val exportedCopyDelivered: Boolean = false,
    val deletedManagedCopy: Boolean = false,
    /** Mobile: the system share sheet could not complete; the managed copy is kept so Save video still works. */
    val shareUnavailableSaveFallback: Boolean = false,
) {
    val canStartRender: Boolean
        get() = visible && !renderBusy &&
            capability.supportsProfile(profile) &&
            (!needsLegacyResampleChoice || legacyResampleAccepted) &&
            phase !is WrappedMotionExportJobPhase.Authorizing &&
            phase !is WrappedMotionExportJobPhase.Rendering &&
            phase !is WrappedMotionExportJobPhase.Unsupported

    val canRetry: Boolean
        get() = visible && !renderBusy &&
            capability.supportsProfile(profile) &&
            phase is WrappedMotionExportJobPhase.Failed &&
            phase.retryable &&
            retryAttempts < MotionJobStateMachine.MAX_ATTEMPTS
}

/** Injectable environment for Wrapped Studio local desktop export (production uses PlatformBridge + TravelDataApi). */
internal data class WrappedMotionExportEnvironment(
    val bridge: PlatformMotionExportBridge,
    val authority: MotionExportAuthority,
    val maxArtifactBytes: Long = DEFAULT_MAX_ARTIFACT_BYTES,
    val maxArtifacts: Int = DEFAULT_MAX_ARTIFACTS,
    val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
    val purgeJournal: MotionArtifactPurgeJournal = InMemoryMotionArtifactPurgeJournal(),
) {
    companion object {
        const val DEFAULT_MAX_ARTIFACT_BYTES = 512L * 1024L * 1024L
        const val DEFAULT_MAX_ARTIFACTS = 4
    }
}

/**
 * Coordinates server-authorized owner desktop export with [MotionArtifactLifecycle] (TV-545),
 * [MotionProfileResolver] (TV-539), and [MotionLocalEncoderPort].
 *
 * Never uses cloud fallback, never enables audio, never silently downgrades 4K/60,
 * and purges managed artifacts on identity switch or account deletion.
 */
internal class WrappedMotionExportController(
    private val scope: CoroutineScope,
    private val environment: WrappedMotionExportEnvironment,
) {
    private val encoder = environment.bridge.encoder
    private var store: MotionArtifactStore? = null
    private var lifecycle: MotionArtifactLifecycle? = null
    private var session: MotionArtifactLifecycle.Session? = null
    private var activeAccountId: String? = null
    private var activeRenderJob: Job? = null
    private val accountLock = Mutex()
    private var accountEpoch = 0L
    private var operationEpoch = 0L
    private data class Selection(val script: MotionScript?, val format: MotionFormat, val year: Int?, val locale: String?)
    private var selectedStory: Selection? = null
    private var jobCounter = 0
    private var closed = false
    private var closeJob: Job? = null
    private var syncingEpoch: Long? = null
    private val pendingPurges = mutableSetOf<String>()

    private val _state = MutableStateFlow(
        WrappedMotionExportUiState(
            visible = false,
            ownerAccess = MotionOwnerAccessResult.Denied,
            capability = encoder.capability,
        ),
    )
    val state: StateFlow<WrappedMotionExportUiState> = _state.asStateFlow()

    /** Retire prior identity before any suspension. Account lifecycle operations are serialized. */
    suspend fun syncAccount(accountId: String?) {
        if (closed) return
        val normalized = accountId?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == activeAccountId && (syncingEpoch != null ||
                normalized == null && session == null && activeRenderJob?.isCompleted != false ||
                session != null && _state.value.visible)) return
        val previous = activeAccountId
        val epoch = ++accountEpoch
        syncingEpoch = epoch
        ++operationEpoch
        activeAccountId = normalized
        selectedStory = null
        activeRenderJob?.cancel()
        _state.value = WrappedMotionExportUiState(capability = encoder.capability)
        if (environment.bridge.artifactLifecycleSupported && previous != null && previous != normalized) markPurge(previous)
        try {
            accountLock.withLock {
                if (epoch != accountEpoch) return@withLock
                withContext(NonCancellable) {
                    clearActiveAccount()
                    if (environment.bridge.artifactLifecycleSupported && (normalized != null || previous != null)) {
                        try {
                            drainPendingPurges()
                        } catch (_: Exception) {
                            releaseStoreAfterFailure()
                            if (epoch == accountEpoch) _state.value = _state.value.copy(
                                phase = WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE),
                            )
                            return@withContext false
                        }
                    }
                    true
                }.let { if (!it) return@withLock }
                if (epoch != accountEpoch || normalized == null) return@withLock
                if (!encoder.capability.supportsLocalExport) {
                    // A previously activated mobile bridge still reconciles persisted files on cold identity changes.
                    // This is local storage cleanup only, never owner authorization or rendering.
                    val reconciled = if (environment.bridge.artifactLifecycleSupported) {
                        withContext(NonCancellable) { activateArtifactLifecycle(normalized) }.also { session = null }
                    } else true
                    if (epoch != accountEpoch) return@withLock
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Unsupported(
                            if (reconciled) MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY
                            else MotionExportUnavailableReason.STORAGE_UNAVAILABLE,
                        ),
                    )
                    return@withLock
                }
                // Reconcile persisted device artifacts even when the new identity is not an owner.
                val activated = withContext(NonCancellable) { activateArtifactLifecycle(normalized) }
                if (epoch != accountEpoch) return@withLock
                val access = environment.authority.checkOwnerDesktopAccess()
                currentCoroutineContext().ensureActive()
                if (epoch != accountEpoch) return@withLock
                if (access !is MotionOwnerAccessResult.Authorized) {
                    if (access is MotionOwnerAccessResult.Denied) {
                        markPurge(normalized)
                        val purged = withContext(NonCancellable) {
                            clearActiveAccount()
                            try {
                                drainPendingPurges()
                                true
                            } catch (_: Exception) {
                                releaseStoreAfterFailure()
                                false
                            }
                        }
                        if (epoch != accountEpoch) return@withLock
                        if (!purged) {
                            _state.value = _state.value.copy(
                                ownerAccess = access,
                                phase = WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE),
                            )
                            return@withLock
                        }
                    }
                    _state.value = _state.value.copy(
                        ownerAccess = access,
                        phase = if (access is MotionOwnerAccessResult.Offline) WrappedMotionExportJobPhase.Offline
                        else WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.OWNER_NOT_AUTHORIZED),
                    )
                    return@withLock
                }
                val initialPhase = when {
                    !encoder.capability.canEncode -> WrappedMotionExportJobPhase.Unsupported(
                        encoder.capability.unsupportedReason ?: MotionExportUnavailableReason.CLEARANCE_PENDING,
                    )
                    !activated -> WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE)
                    !encoder.capability.supportsProfile(_state.value.profile) ->
                        WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.ENCODER_UNAVAILABLE)
                    else -> WrappedMotionExportJobPhase.Idle
                }
                _state.value = _state.value.copy(visible = true, ownerAccess = access, phase = initialPhase)
            }
        } finally {
            if (syncingEpoch == epoch) syncingEpoch = null
        }
    }

    /** Explicit erasure, including cold-start cleanup before any Wrapped panel or session. */
    suspend fun eraseAccount(accountId: String) {
        if (!environment.bridge.artifactLifecycleSupported) return
        require(accountId.isNotBlank())
        check(!closed) { "Motion artifact owner is closed" }
        ++accountEpoch
        ++operationEpoch
        syncingEpoch = null
        activeAccountId = null
        selectedStory = null
        activeRenderJob?.cancel()
        _state.value = WrappedMotionExportUiState(capability = encoder.capability)
        markPurge(accountId)
        withContext(NonCancellable) {
            accountLock.withLock {
                clearActiveAccount()
                try {
                    // A known account must be durably fenced before deleting its committed files.
                    purgeKnownAccount(accountId)
                    drainPendingPurges()
                } catch (e: Exception) {
                    releaseStoreAfterFailure()
                    throw e
                }
            }
        }
    }

    /** A normal logout also uses the durable purge path; the host terminates auth even on failure. */
    suspend fun onAccountDeletedOrLoggedOut() {
        val account = activeAccountId ?: return
        eraseAccount(account)
    }

    fun belongsToAccount(accountId: String): Boolean =
        !closed && activeAccountId == accountId && _state.value.visible

    /** App disposal closes the single device lease; ordinary shutdown retains valid artifacts. */
    fun close(): Job {
        closeJob?.let { return it }
        closed = true
        ++accountEpoch
        ++operationEpoch
        syncingEpoch = null
        activeRenderJob?.cancel()
        _state.value = WrappedMotionExportUiState(capability = encoder.capability)
        return scope.launch(start = CoroutineStart.UNDISPATCHED) {
            withContext(NonCancellable) {
                accountLock.withLock {
                    clearActiveAccount()
                    if (environment.bridge.artifactLifecycleSupported) runCatching { drainPendingPurges() }
                    releaseStoreAfterFailure()
                }
            }
        }.also { closeJob = it }
    }

    /** Retire in memory immediately and try to record before any suspension. Destructive account cleanup
     * must still pass the strict journal write in purgeKnownAccount; a failed write is not durable evidence. */
    private fun markPurge(accountId: String) {
        pendingPurges += accountId
        runCatching { environment.purgeJournal.mark(accountId) }
    }

    private suspend fun purgeKnownAccount(accountId: String, manager: MotionArtifactLifecycle? = null) {
        // Retry a failed initial journal write before touching committed files. If it still fails, the
        // caller reports unavailable storage and the in-process marker remains; do not activate.
        pendingPurges += accountId
        environment.purgeJournal.mark(accountId)
        (manager ?: ensureLifecycle()).purgeAccount(accountId)
        // Do not claim success if the durable marker cannot be updated.
        environment.purgeJournal.clear(accountId)
        pendingPurges -= accountId
    }

    private suspend fun drainPendingPurges() {
        val accounts = environment.purgeJournal.pending() + pendingPurges
        for (account in accounts) purgeKnownAccount(account)
    }

    /** Updates target 4K/60 profile, resource estimate, and legacy 30 fps disclosure for the current Studio selection. */
    fun updateSelection(story: WrappedMotionStory?, format: MotionFormat, year: Int? = null, locale: String? = null) {
        val profile = MotionOutputProfile.native(format)
        val plannerScript = story?.plannerScript
        val nextSelection = Selection(plannerScript, format, year, locale)
        val selectionChanged = selectedStory != nextSelection
        selectedStory = nextSelection
        if (selectionChanged) retireRender()
        val resolution = plannerScript?.let { MotionProfileResolver.resolve(it, acceptLegacyResample = false) }
        val needsLegacy = resolution is MotionProfileResolution.NeedsExplicitChoice
        val outputFrames = when (resolution) {
            is MotionProfileResolution.Resolved -> resolution.outputFrames
            is MotionProfileResolution.NeedsExplicitChoice ->
                (story.timeline?.totalFrames?.times(2)) ?: MotionOutputProfile.NATIVE_MIN_FRAMES
            else -> (story?.timeline?.totalFrames?.times(2)) ?: MotionOutputProfile.NATIVE_MIN_FRAMES
        }.coerceIn(profile.minFrames, profile.maxFrames)
        val estimate = MotionResourceEstimate.forProfile(profile, outputFrames)
        val current = _state.value
        // An iPhone may support just one of the two native aspect ratios. An
        // unsupported selection must have an explicit reason, not an unexplained
        // disabled button. Recovery is possible only for a live authorized store:
        // never turn a storage, clearance or identity failure into Ready/Idle.
        val profileUnavailable = current.visible && session != null && encoder.capability.canEncode &&
            !encoder.capability.supportsProfile(profile)
        val profileRestored = current.visible && session != null && encoder.capability.supportsProfile(profile) &&
            (current.phase as? WrappedMotionExportJobPhase.Unsupported)?.reason == MotionExportUnavailableReason.ENCODER_UNAVAILABLE
        val resetPhase = if (profileUnavailable) {
            WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.ENCODER_UNAVAILABLE)
        } else if (profileRestored) {
            WrappedMotionExportJobPhase.Idle
        } else if (selectionChanged && (current.phase is WrappedMotionExportJobPhase.Ready ||
            current.phase is WrappedMotionExportJobPhase.Authorizing ||
            current.phase is WrappedMotionExportJobPhase.Rendering ||
            current.phase is WrappedMotionExportJobPhase.Failed ||
            current.phase is WrappedMotionExportJobPhase.Cancelled ||
            current.phase is WrappedMotionExportJobPhase.Evicted)
        ) {
            if (!encoder.capability.canEncode) {
                WrappedMotionExportJobPhase.Unsupported(
                    encoder.capability.unsupportedReason ?: MotionExportUnavailableReason.CLEARANCE_PENDING,
                )
            } else WrappedMotionExportJobPhase.Idle
        } else current.phase
        _state.value = current.copy(
            profile = profile,
            resourceEstimate = estimate,
            needsLegacyResampleChoice = needsLegacy,
            legacyResampleAccepted = if (!needsLegacy || selectionChanged) false else current.legacyResampleAccepted,
            phase = resetPhase,
            exportedCopyDelivered = if (selectionChanged) false else current.exportedCopyDelivered,
            deletedManagedCopy = if (selectionChanged) false else current.deletedManagedCopy,
            shareUnavailableSaveFallback = if (selectionChanged) false else current.shareUnavailableSaveFallback,
        )
    }

    fun setLegacyResampleAccepted(accepted: Boolean) {
        if (!_state.value.renderBusy) _state.value = _state.value.copy(legacyResampleAccepted = accepted)
    }

    /** Starts an explicit local desktop render after server revision verification and single-slot acquisition. */
    fun startRender(story: WrappedMotionStory?, year: Int?, locale: String, format: MotionFormat, isRetry: Boolean = false) {
        val current = _state.value
        if (!current.visible || current.renderBusy || activeRenderJob?.isCompleted == false) return
        val profile = MotionOutputProfile.native(format)
        if (!encoder.capability.supportsProfile(profile)) {
            _state.value = current.copy(
                phase = WrappedMotionExportJobPhase.Unsupported(
                    encoder.capability.unsupportedReason ?: MotionExportUnavailableReason.ENCODER_UNAVAILABLE,
                ),
            )
            return
        }
        val plannerScript = story?.plannerScript ?: run {
            _state.value = current.copy(
                phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.UNSUPPORTED_PROFILE, retryable = false),
            )
            return
        }
        val selection = selectedStory ?: return
        if (selection.script != plannerScript || selection.format != format ||
            selection.locale != null && (selection.locale != locale || selection.year != year)
        ) return
        val resolution = when (val resolved = MotionProfileResolver.resolve(plannerScript, current.legacyResampleAccepted)) {
            is MotionProfileResolution.Resolved -> resolved
            is MotionProfileResolution.NeedsExplicitChoice -> {
                _state.value = current.copy(
                    needsLegacyResampleChoice = true,
                    phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.LEGACY_CHOICE_REQUIRED, retryable = false),
                )
                return
            }
            is MotionProfileResolution.Unsupported -> {
                _state.value = current.copy(
                    phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.UNSUPPORTED_PROFILE, retryable = false),
                )
                return
            }
        }
        val currentLifecycle = lifecycle
        val currentSession = session
        if (currentLifecycle == null || currentSession == null) {
            _state.value = current.copy(
                phase = WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE),
            )
            return
        }
        val nextAttempt = if (isRetry) current.retryAttempts + 1 else 1
        if (nextAttempt > MotionJobStateMachine.MAX_ATTEMPTS) return

        _state.value = current.copy(
            profile = resolution.profile,
            resourceEstimate = MotionResourceEstimate.forProfile(resolution.profile, resolution.outputFrames),
            phase = WrappedMotionExportJobPhase.Authorizing,
            retryAttempts = nextAttempt,
            renderBusy = true,
            exportedCopyDelivered = false,
            deletedManagedCopy = false,
            shareUnavailableSaveFallback = false,
        )

        val epoch = ++operationEpoch
        val identity = accountEpoch
        fun currentOperation() = identity == accountEpoch && epoch == operationEpoch && session === currentSession
        val job = scope.launch(start = CoroutineStart.LAZY) {
            var pending: MotionArtifactLifecycle.Render? = null
            var publishedArtifact: MotionArtifact? = null
            var retained = false
            var acceptProgress = true
            try {
                val authResult = environment.authority.authorizeRevision(year, locale, plannerScript)
                currentCoroutineContext().ensureActive()
                if (!currentOperation()) return@launch
                val authorized = (authResult as? MotionRevisionAuthorizationResult.Authorized)?.revision
                if (authorized == null) {
                    if (authResult == MotionRevisionAuthorizationResult.Unauthorized) {
                        _state.value = _state.value.copy(visible = false, ownerAccess = MotionOwnerAccessResult.Denied)
                        val account = currentSession.scope.accountId
                        markPurge(account)
                        try {
                            purgeKnownAccount(account, currentLifecycle)
                        } catch (_: Exception) {
                            // Persisted or in-process tombstone remains for the next contact.
                        }
                    }
                    if (currentOperation()) _state.value = _state.value.copy(phase = authorizationFailure(authResult))
                    return@launch
                }
                if (authorized.scriptHash != MotionCanonical.hash(plannerScript) || authorized.format != format) {
                    _state.value = _state.value.copy(phase = authorizationFailure(MotionRevisionAuthorizationResult.InvalidManifest))
                    return@launch
                }
                currentLifecycle.onContact(currentSession, MotionArtifactContact.VERIFIED)
                currentCoroutineContext().ensureActive()
                if (!currentOperation()) return@launch
                val pin = localExportPin(authorized.manifestHash, RENDERER_VERSION, current.legacyResampleAccepted)
                val jobId = "wrapped-export-${++jobCounter}"
                val render = currentLifecycle.begin(currentSession, jobId, authorized.scriptHash, JOB_TTL_MS)
                pending = render
                currentCoroutineContext().ensureActive()
                if (!currentOperation()) return@launch
                val request = MotionLocalExportRequest(
                    authorizedRevision = authorized,
                    profile = resolution.profile,
                    outputFrames = resolution.outputFrames,
                    acceptLegacyResample = current.legacyResampleAccepted,
                    rendererVersion = RENDERER_VERSION,
                    localExportPin = pin,
                    jobRevision = render.revision,
                )
                val outcome = encoder.encode(
                    request = request,
                    onProgress = { progress ->
                        if (acceptProgress && currentOperation()) _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Rendering(progress))
                    },
                    writeVideo = { bytes ->
                        if (!currentOperation()) throw CancellationException("Export retired")
                        appendChunked(currentLifecycle, currentSession, render, MotionArtifactPart.VIDEO, bytes)
                    },
                    writePoster = { bytes ->
                        if (!currentOperation()) throw CancellationException("Export retired")
                        appendChunked(currentLifecycle, currentSession, render, MotionArtifactPart.POSTER, bytes)
                    },
                )
                acceptProgress = false
                currentCoroutineContext().ensureActive()
                if (!currentOperation()) return@launch
                when (outcome) {
                    is MotionLocalEncodeOutcome.Succeeded -> {
                        val published = currentLifecycle.publish(currentSession, render, outcome.validatedRevision)
                        publishedArtifact = published
                        currentCoroutineContext().ensureActive()
                        if (!currentOperation()) return@launch
                        val period = year?.toString() ?: "all-time"
                        val fileName = "tripventory-wrapped-$period-${resolution.profile.width}x${resolution.profile.height}-60fps.mp4"
                        _state.value = _state.value.copy(
                            phase = WrappedMotionExportJobPhase.Ready(
                                artifactId = published.id,
                                expiresAtMs = published.expiresAtMs,
                                videoBytes = published.videoBytes,
                                manifestHash = authorized.manifestHash,
                                projectId = authorized.projectId,
                                revision = authorized.revision,
                                fileName = fileName,
                                legacyResampled = !resolution.claimsNativeCadence,
                            ),
                        )
                        retained = true
                    }
                    MotionLocalEncodeOutcome.Cancelled ->
                        _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
                    is MotionLocalEncodeOutcome.Failed ->
                        _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.ENCODE_FAILED, outcome.retryable))
                }
            } catch (_: CancellationException) {
                if (currentOperation()) _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
            } catch (e: MotionArtifactException) {
                if (currentOperation()) _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            } finally {
                acceptProgress = false
                withContext(NonCancellable) {
                    if (!retained) {
                        publishedArtifact?.let { runCatching { currentLifecycle.delete(currentSession, it.id) } }
                        pending?.let { runCatching { currentLifecycle.cancel(currentSession, it) } }
                    }
                }
                if (identity == accountEpoch && epoch == operationEpoch) {
                    _state.value = _state.value.copy(renderBusy = false)
                }
            }
        }
        activeRenderJob = job
        job.start()
    }

    /** Retire callbacks synchronously; do not release the active slot before cleanup finishes. */
    private fun retireRender() {
        val epoch = ++operationEpoch
        val identity = accountEpoch
        val job = activeRenderJob ?: return
        if (job.isCompleted) {
            _state.value = _state.value.copy(renderBusy = false)
            return
        }
        job.cancel()
        scope.launch {
            job.join()
            if (identity == accountEpoch && epoch == operationEpoch) _state.value = _state.value.copy(renderBusy = false)
        }
    }

    fun cancelRender() {
        if (activeRenderJob?.isCompleted != false) return
        retireRender()
        if (_state.value.visible) _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
    }

    private fun authorizationFailure(result: MotionRevisionAuthorizationResult): WrappedMotionExportJobPhase = when (result) {
        MotionRevisionAuthorizationResult.Offline -> WrappedMotionExportJobPhase.Offline
        MotionRevisionAuthorizationResult.Unauthorized -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.UNAUTHORIZED, false)
        MotionRevisionAuthorizationResult.StaleFacts -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.STALE_FACTS, true)
        MotionRevisionAuthorizationResult.StaleRules -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.STALE_RULES, false)
        MotionRevisionAuthorizationResult.Superseded -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.SUPERSEDED, true)
        MotionRevisionAuthorizationResult.InvalidManifest -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.INVALID_MANIFEST, false)
        MotionRevisionAuthorizationResult.QuotaReached -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.QUOTA_EXCEEDED, false)
        is MotionRevisionAuthorizationResult.Authorized -> error("Expected authorization refusal")
    }

    /** Revalidate the exact revision and current scope before handing private bytes to the OS. */
    suspend fun deliverArtifact(
        share: Boolean,
        deliver: (fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean,
    ): Boolean {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return false
        val currentLifecycle = lifecycle ?: return false
        val currentSession = session ?: return false
        val identity = accountEpoch
        val epoch = operationEpoch
        fun stillCurrent() = identity == accountEpoch && epoch == operationEpoch &&
            session === currentSession && _state.value.visible && _state.value.phase == ready
        val check = environment.authority.revalidateRevision(ready.projectId, ready.revision)
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) return false
        val authorized = (check as? MotionRevisionAuthorizationResult.Authorized)?.revision
        val refusal = when {
            authorized == null -> check
            authorized.projectId != ready.projectId || authorized.revision != ready.revision ||
                authorized.manifestHash != ready.manifestHash -> MotionRevisionAuthorizationResult.InvalidManifest
            else -> null
        }
        if (refusal != null) {
            // Offline cannot establish authorization. Preserve the local copy until
            // retention/contact, but never hand it to the OS on an unverified claim.
            if (refusal == MotionRevisionAuthorizationResult.Unauthorized) {
                _state.value = _state.value.copy(visible = false, ownerAccess = MotionOwnerAccessResult.Denied)
                val account = currentSession.scope.accountId
                markPurge(account)
                try {
                    purgeKnownAccount(account, currentLifecycle)
                } catch (_: Exception) {
                    // Tombstone remains; no stale bytes may be delivered.
                }
            } else if (refusal != MotionRevisionAuthorizationResult.Offline) {
                try {
                    currentLifecycle.delete(currentSession, ready.artifactId)
                } catch (_: MotionArtifactException) {
                    markPurge(currentSession.scope.accountId)
                    if (identity == accountEpoch && epoch == operationEpoch) {
                        _state.value = _state.value.copy(visible = false)
                    }
                }
            }
            if (identity == accountEpoch && epoch == operationEpoch && session === currentSession && _state.value.phase == ready) {
                _state.value = _state.value.copy(phase = authorizationFailure(refusal))
            }
            return false
        }
        val ok = try {
            val stream = environment.bridge.videoDelivery
            if (stream != null) {
                stream.deliver(ready.fileName, share) { write ->
                    streamVideo(currentLifecycle, currentSession, ready.artifactId, ready.videoBytes, ::stillCurrent, write)
                }
            } else {
                if (ready.videoBytes !in 1..minOf(environment.maxArtifactBytes, Int.MAX_VALUE.toLong())) {
                    artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
                }
                val bytes = ByteArray(ready.videoBytes.toInt())
                var offset = 0
                streamVideo(currentLifecycle, currentSession, ready.artifactId, ready.videoBytes, ::stillCurrent) {
                    it.copyInto(bytes, offset)
                    offset += it.size
                }
                deliver(ready.fileName, "video/mp4", bytes, share)
            }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            return false
        } catch (e: MotionArtifactException) {
            if (stillCurrent()) _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            return false
        }
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) return false
        if (stillCurrent()) {
            if (ok) {
                _state.value = _state.value.copy(exportedCopyDelivered = true, shareUnavailableSaveFallback = false)
            } else if (share && encoder.capability.isMobile) {
                // No share target (e.g. Instagram/other app missing): keep the verified copy and offer Save video.
                _state.value = _state.value.copy(exportedCopyDelivered = false, shareUnavailableSaveFallback = true)
            } else {
                _state.value = _state.value.copy(
                    phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.SHARE_FAILED, retryable = true),
                )
            }
        }
        return ok
    }

    /** Deletes the app-managed local copy immediately. Copies already saved/shared elsewhere remain outside app control. */
    suspend fun deleteManagedArtifact() {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return
        val currentLifecycle = lifecycle ?: return
        val currentSession = session ?: return
        val epoch = ++operationEpoch
        val identity = accountEpoch
        fun stillCurrent() = identity == accountEpoch && epoch == operationEpoch && session === currentSession && _state.value.phase == ready
        try {
            currentLifecycle.delete(currentSession, ready.artifactId)
        } catch (e: MotionArtifactException) {
            if (stillCurrent()) _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            return
        }
        if (stillCurrent()) _state.value = _state.value.copy(
            phase = WrappedMotionExportJobPhase.Idle,
            deletedManagedCopy = true,
            shareUnavailableSaveFallback = false,
        )
    }

    /** Checks whether a currently shown Ready artifact is still present and unexpired in the local store. */
    suspend fun verifyManagedArtifactPresent() {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return
        val currentLifecycle = lifecycle ?: return
        val currentSession = session ?: return
        val identity = accountEpoch
        val epoch = operationEpoch
        fun stillCurrent() = identity == accountEpoch && epoch == operationEpoch && session === currentSession && _state.value.phase == ready
        val available = try {
            currentLifecycle.available(currentSession)
        } catch (e: MotionArtifactException) {
            if (stillCurrent()) _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            return
        }
        if (stillCurrent() && available.none { it.id == ready.artifactId }) {
            _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Evicted)
        }
    }

    private fun ensureLifecycle(): MotionArtifactLifecycle {
        val opened = store ?: environment.bridge.artifactStoreFactory().also { store = it }
        return lifecycle ?: MotionArtifactLifecycle(
            deviceId = environment.bridge.deviceId,
            store = opened,
            maxBytes = environment.maxArtifactBytes,
            maxArtifacts = environment.maxArtifacts,
            nowMs = environment.nowMs,
        ).also { lifecycle = it }
    }

    private suspend fun activateArtifactLifecycle(accountId: String): Boolean = try {
        session = ensureLifecycle().activate(
            accountId,
            beforeForeignAccountPurge = { foreignAccount ->
                // Unlike best-effort in-memory retirement, cold-discovered owners must be durably
                // fenced before deleting any file. Failure to record the marker blocks activation.
                pendingPurges += foreignAccount
                environment.purgeJournal.mark(foreignAccount)
            },
            afterForeignAccountPurge = { foreignAccount ->
                environment.purgeJournal.clear(foreignAccount)
                pendingPurges -= foreignAccount
            },
        )
        true
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        releaseStoreAfterFailure()
        false
    }

    private suspend fun clearActiveAccount() {
        val job = activeRenderJob
        job?.cancel()
        job?.join()
        activeRenderJob = null
        session = null
    }

    private suspend fun releaseStoreAfterFailure() {
        session = null
        runCatching { lifecycle?.close() ?: store?.close() }
        lifecycle = null
        store = null
    }

    private suspend fun appendChunked(
        manager: MotionArtifactLifecycle,
        activeSession: MotionArtifactLifecycle.Session,
        render: MotionArtifactLifecycle.Render,
        part: MotionArtifactPart,
        bytes: ByteArray,
    ) {
        var offset = 0
        while (offset < bytes.size) {
            val end = minOf(offset + MotionArtifactLifecycle.MAX_CHUNK_BYTES, bytes.size)
            val chunk = if (offset == 0 && end == bytes.size) bytes else bytes.copyOfRange(offset, end)
            manager.append(activeSession, render, part, chunk)
            offset = end
        }
    }

    private suspend fun streamVideo(
        manager: MotionArtifactLifecycle,
        activeSession: MotionArtifactLifecycle.Session,
        artifactId: String,
        expectedBytes: Long,
        stillCurrent: () -> Boolean,
        write: suspend (ByteArray) -> Unit,
    ) {
        if (expectedBytes !in 1..environment.maxArtifactBytes) artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
        var offset = 0L
        while (offset < expectedBytes) {
            currentCoroutineContext().ensureActive()
            if (!stillCurrent()) throw CancellationException("Export retired")
            val length = minOf(MotionArtifactLifecycle.MAX_CHUNK_BYTES.toLong(), expectedBytes - offset).toInt()
            val chunk = manager.read(activeSession, artifactId, MotionArtifactPart.VIDEO, offset, length)
            if (chunk.isEmpty() || chunk.size > length) artifactFailure(MotionArtifactFailure.MISSING)
            write(chunk)
            offset += chunk.size
        }
        currentCoroutineContext().ensureActive()
        if (!stillCurrent()) throw CancellationException("Export retired")
    }

    private fun mapArtifactFailure(failure: MotionArtifactFailure): WrappedMotionExportJobPhase = when (failure) {
        MotionArtifactFailure.QUOTA_EXCEEDED ->
            WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.QUOTA_EXCEEDED, retryable = false)
        MotionArtifactFailure.MISSING, MotionArtifactFailure.EXPIRED -> WrappedMotionExportJobPhase.Evicted
        MotionArtifactFailure.UNSUPPORTED ->
            WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE)
        MotionArtifactFailure.STORAGE_UNAVAILABLE ->
            WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.STORAGE_UNAVAILABLE, retryable = true)
        MotionArtifactFailure.ACCESS_DENIED ->
            WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.UNAUTHORIZED, retryable = false)
        else -> WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.ENCODE_FAILED, retryable = true)
    }

    companion object {
        const val RENDERER_VERSION = "compose-vector-v1"
        const val JOB_TTL_MS = 60L * 60L * 1000L
    }
}
