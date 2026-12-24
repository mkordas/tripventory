package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.MotionArtifact
import io.tripventory.compose.motion.artifacts.MotionArtifactContact
import io.tripventory.compose.motion.artifacts.MotionArtifactException
import io.tripventory.compose.motion.artifacts.MotionArtifactFailure
import io.tripventory.compose.motion.artifacts.MotionArtifactLifecycle
import io.tripventory.compose.motion.artifacts.MotionArtifactPart
import io.tripventory.compose.motion.artifacts.MotionArtifactStore
import io.tripventory.compose.wrapped.WrappedMotionStory
import io.tripventory.shared.domain.motion.MotionFormat
import io.tripventory.shared.domain.motion.MotionJobStateMachine
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.motion.MotionProfileResolution
import io.tripventory.shared.domain.motion.MotionProfileResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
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
    /** True ONLY for a server-authorized owner on desktop. Never true on Web/Android/iOS or non-owner accounts. */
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
    val exportedCopyDelivered: Boolean = false,
    val deletedManagedCopy: Boolean = false,
) {
    val canStartRender: Boolean
        get() = visible &&
            capability.supportsProfile(profile) &&
            (!needsLegacyResampleChoice || legacyResampleAccepted) &&
            phase !is WrappedMotionExportJobPhase.Authorizing &&
            phase !is WrappedMotionExportJobPhase.Rendering &&
            phase !is WrappedMotionExportJobPhase.Unsupported

    val canRetry: Boolean
        get() = visible &&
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
    private var activeRenderHandle: MotionArtifactLifecycle.Render? = null
    private var jobCounter = 0

    private val _state = MutableStateFlow(
        WrappedMotionExportUiState(
            visible = false,
            ownerAccess = MotionOwnerAccessResult.Denied,
            capability = encoder.capability,
        ),
    )
    val state: StateFlow<WrappedMotionExportUiState> = _state.asStateFlow()

    /** Activates or switches account scope. Cancels any in-flight render and clears previous account artifacts. */
    suspend fun syncAccount(accountId: String?) {
        val normalized = accountId?.trim()?.takeIf { it.isNotEmpty() }
        if (normalized == activeAccountId && (normalized == null || session != null)) return
        clearActiveAccount(purge = true)
        activeAccountId = normalized
        if (normalized == null) return
        if (!encoder.capability.isDesktop) {
            _state.value = WrappedMotionExportUiState(
                visible = false,
                ownerAccess = MotionOwnerAccessResult.Denied,
                capability = encoder.capability,
                phase = WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY),
            )
            return
        }
        val access = environment.authority.checkOwnerDesktopAccess()
        val visible = access is MotionOwnerAccessResult.Authorized
        if (!visible) {
            _state.value = _state.value.copy(
                visible = false,
                ownerAccess = access,
                phase = if (access is MotionOwnerAccessResult.Offline) WrappedMotionExportJobPhase.Offline
                else WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.OWNER_NOT_AUTHORIZED),
            )
            return
        }
        val activated = activateArtifactLifecycle(normalized)
        val initialPhase = when {
            !encoder.capability.canEncode -> WrappedMotionExportJobPhase.Unsupported(
                encoder.capability.unsupportedReason ?: MotionExportUnavailableReason.CLEARANCE_PENDING,
            )
            !activated -> WrappedMotionExportJobPhase.Unsupported(MotionExportUnavailableReason.STORAGE_UNAVAILABLE)
            else -> WrappedMotionExportJobPhase.Idle
        }
        _state.value = _state.value.copy(
            visible = true,
            ownerAccess = access,
            phase = initialPhase,
            retryAttempts = 0,
            exportedCopyDelivered = false,
            deletedManagedCopy = false,
        )
    }

    /** Called when the signed-in account is deleted or logged out; cancels active renders and purges managed copies. */
    suspend fun onAccountDeletedOrLoggedOut() {
        clearActiveAccount(purge = true)
        activeAccountId = null
        _state.value = WrappedMotionExportUiState(
            visible = false,
            ownerAccess = MotionOwnerAccessResult.Denied,
            capability = encoder.capability,
        )
    }

    /** Updates target 4K/60 profile, resource estimate, and legacy 30 fps disclosure for the current Studio selection. */
    fun updateSelection(story: WrappedMotionStory?, format: MotionFormat) {
        val profile = MotionOutputProfile.native(format)
        val plannerScript = story?.plannerScript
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
        val resetPhase = if (current.phase is WrappedMotionExportJobPhase.Ready ||
            current.phase is WrappedMotionExportJobPhase.Failed ||
            current.phase is WrappedMotionExportJobPhase.Cancelled ||
            current.phase is WrappedMotionExportJobPhase.Evicted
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
            legacyResampleAccepted = if (!needsLegacy) false else current.legacyResampleAccepted,
            phase = resetPhase,
            exportedCopyDelivered = false,
            deletedManagedCopy = false,
        )
    }

    fun setLegacyResampleAccepted(accepted: Boolean) {
        _state.value = _state.value.copy(legacyResampleAccepted = accepted)
    }

    /** Starts an explicit local desktop render after server revision verification and single-slot acquisition. */
    fun startRender(story: WrappedMotionStory?, year: Int?, locale: String, format: MotionFormat, isRetry: Boolean = false) {
        val current = _state.value
        if (!current.visible) return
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
        if (activeRenderJob?.isActive == true) return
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
            exportedCopyDelivered = false,
            deletedManagedCopy = false,
        )

        activeRenderJob = scope.launch {
            val authResult = environment.authority.authorizeRevision(year, locale, plannerScript)
            val authorized = when (authResult) {
                is MotionRevisionAuthorizationResult.Authorized -> authResult.revision
                MotionRevisionAuthorizationResult.Offline -> {
                    currentLifecycle.onContact(currentSession, MotionArtifactContact.OFFLINE)
                    _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Offline)
                    return@launch
                }
                MotionRevisionAuthorizationResult.Unauthorized -> {
                    currentLifecycle.onContact(currentSession, MotionArtifactContact.REVOKED)
                    _state.value = _state.value.copy(
                        visible = false,
                        ownerAccess = MotionOwnerAccessResult.Denied,
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.UNAUTHORIZED, retryable = false),
                    )
                    return@launch
                }
                MotionRevisionAuthorizationResult.StaleFacts -> {
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.STALE_FACTS, retryable = true),
                    )
                    return@launch
                }
                MotionRevisionAuthorizationResult.StaleRules -> {
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.STALE_RULES, retryable = false),
                    )
                    return@launch
                }
                MotionRevisionAuthorizationResult.Superseded -> {
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.SUPERSEDED, retryable = true),
                    )
                    return@launch
                }
                MotionRevisionAuthorizationResult.InvalidManifest -> {
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.INVALID_MANIFEST, retryable = false),
                    )
                    return@launch
                }
                MotionRevisionAuthorizationResult.QuotaReached -> {
                    _state.value = _state.value.copy(
                        phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.QUOTA_EXCEEDED, retryable = false),
                    )
                    return@launch
                }
            }

            currentLifecycle.onContact(currentSession, MotionArtifactContact.VERIFIED)
            val pin = localExportPin(authorized.manifestHash, RENDERER_VERSION, current.legacyResampleAccepted)
            val jobId = "wrapped-export-${++jobCounter}"
            val render = try {
                currentLifecycle.begin(currentSession, jobId, authorized.scriptHash, JOB_TTL_MS)
            } catch (e: MotionArtifactException) {
                _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
                return@launch
            }
            activeRenderHandle = render
            val request = MotionLocalExportRequest(
                authorizedRevision = authorized,
                profile = resolution.profile,
                outputFrames = resolution.outputFrames,
                acceptLegacyResample = current.legacyResampleAccepted,
                rendererVersion = RENDERER_VERSION,
                localExportPin = pin,
                jobRevision = render.revision,
            )
            try {
                val outcome = encoder.encode(
                    request = request,
                    onProgress = { progress ->
                        _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Rendering(progress))
                    },
                    writeVideo = { bytes -> appendChunked(currentLifecycle, currentSession, render, MotionArtifactPart.VIDEO, bytes) },
                    writePoster = { bytes -> appendChunked(currentLifecycle, currentSession, render, MotionArtifactPart.POSTER, bytes) },
                )
                when (outcome) {
                    is MotionLocalEncodeOutcome.Succeeded -> {
                        val published = currentLifecycle.publish(currentSession, render, outcome.validatedRevision)
                        val period = year?.toString() ?: "all-time"
                        val fileName = "tripventory-wrapped-$period-${resolution.profile.width}x${resolution.profile.height}-60fps.mp4"
                        _state.value = _state.value.copy(
                            phase = WrappedMotionExportJobPhase.Ready(
                                artifactId = published.id,
                                expiresAtMs = published.expiresAtMs,
                                videoBytes = published.videoBytes,
                                manifestHash = authorized.manifestHash,
                                fileName = fileName,
                                legacyResampled = !resolution.claimsNativeCadence,
                            ),
                        )
                    }
                    MotionLocalEncodeOutcome.Cancelled -> {
                        runCatching { currentLifecycle.cancel(currentSession, render) }
                        _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
                    }
                    is MotionLocalEncodeOutcome.Failed -> {
                        runCatching { currentLifecycle.cancel(currentSession, render) }
                        _state.value = _state.value.copy(
                            phase = WrappedMotionExportJobPhase.Failed(
                                reason = MotionExportFailureReason.ENCODE_FAILED,
                                retryable = outcome.retryable,
                            ),
                        )
                    }
                }
            } catch (_: CancellationException) {
                runCatching { currentLifecycle.cancel(currentSession, render) }
                if (_state.value.visible) {
                    _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
                }
            } catch (e: MotionArtifactException) {
                runCatching { currentLifecycle.cancel(currentSession, render) }
                _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            } finally {
                activeRenderHandle = null
            }
        }
    }

    /** Explicitly cancels an active render and discards any staged temporary files. */
    fun cancelRender() {
        val job = activeRenderJob
        val render = activeRenderHandle
        val currentLifecycle = lifecycle
        val currentSession = session
        activeRenderJob = null
        activeRenderHandle = null
        job?.cancel()
        if (render != null && currentLifecycle != null && currentSession != null) {
            scope.launch {
                runCatching { currentLifecycle.cancel(currentSession, render) }
            }
        }
        if (_state.value.visible) {
            _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Cancelled)
        }
    }

    /** Hands the managed local MP4 to the OS save/share sheet. Detects storage eviction or 7-day expiry honestly. */
    suspend fun deliverArtifact(
        share: Boolean,
        deliver: (fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean,
    ): Boolean {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return false
        val currentLifecycle = lifecycle ?: return false
        val currentSession = session ?: return false
        val bytes = try {
            readAllVideoBytes(currentLifecycle, currentSession, ready.artifactId, ready.videoBytes)
        } catch (e: MotionArtifactException) {
            if (e.failure == MotionArtifactFailure.MISSING || e.failure == MotionArtifactFailure.EXPIRED) {
                _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Evicted)
            } else {
                _state.value = _state.value.copy(phase = mapArtifactFailure(e.failure))
            }
            return false
        }
        val ok = deliver(ready.fileName, "video/mp4", bytes, share)
        if (ok) {
            _state.value = _state.value.copy(exportedCopyDelivered = true)
        } else {
            _state.value = _state.value.copy(
                phase = WrappedMotionExportJobPhase.Failed(MotionExportFailureReason.SHARE_FAILED, retryable = true),
            )
        }
        return ok
    }

    /** Deletes the app-managed local copy immediately. Copies already saved/shared elsewhere remain outside app control. */
    suspend fun deleteManagedArtifact() {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return
        val currentLifecycle = lifecycle ?: return
        val currentSession = session ?: return
        try {
            currentLifecycle.delete(currentSession, ready.artifactId)
        } catch (e: MotionArtifactException) {
            if (e.failure == MotionArtifactFailure.MISSING || e.failure == MotionArtifactFailure.EXPIRED) {
                _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Evicted)
                return
            }
        }
        _state.value = _state.value.copy(
            phase = WrappedMotionExportJobPhase.Idle,
            deletedManagedCopy = true,
        )
    }

    /** Checks whether a currently shown Ready artifact is still present and unexpired in the local store. */
    suspend fun verifyManagedArtifactPresent() {
        val ready = _state.value.phase as? WrappedMotionExportJobPhase.Ready ?: return
        val currentLifecycle = lifecycle ?: return
        val currentSession = session ?: return
        val available = try {
            currentLifecycle.available(currentSession)
        } catch (_: MotionArtifactException) {
            _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Evicted)
            return
        }
        if (available.none { it.id == ready.artifactId }) {
            _state.value = _state.value.copy(phase = WrappedMotionExportJobPhase.Evicted)
        }
    }

    private suspend fun activateArtifactLifecycle(accountId: String): Boolean = try {
        val opened = store ?: environment.bridge.artifactStoreFactory().also { store = it }
        val manager = lifecycle ?: MotionArtifactLifecycle(
            deviceId = environment.bridge.deviceId,
            store = opened,
            maxBytes = environment.maxArtifactBytes,
            maxArtifacts = environment.maxArtifacts,
            nowMs = environment.nowMs,
        ).also { lifecycle = it }
        session = manager.activate(accountId)
        true
    } catch (_: MotionArtifactException) {
        session = null
        false
    }

    private suspend fun clearActiveAccount(purge: Boolean) {
        activeRenderJob?.cancel()
        activeRenderJob = null
        val render = activeRenderHandle
        activeRenderHandle = null
        val currentLifecycle = lifecycle
        val currentSession = session
        session = null
        if (currentLifecycle != null && currentSession != null) {
            if (render != null) runCatching { currentLifecycle.cancel(currentSession, render) }
            if (purge) runCatching { currentLifecycle.logout(currentSession) }
        }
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

    private suspend fun readAllVideoBytes(
        manager: MotionArtifactLifecycle,
        activeSession: MotionArtifactLifecycle.Session,
        artifactId: String,
        expectedBytes: Long,
    ): ByteArray {
        val chunks = mutableListOf<ByteArray>()
        var offset = 0L
        var total = 0
        while (offset < expectedBytes) {
            val length = minOf(MotionArtifactLifecycle.MAX_CHUNK_BYTES.toLong(), expectedBytes - offset).toInt()
            val chunk = manager.read(activeSession, artifactId, MotionArtifactPart.VIDEO, offset, length)
            if (chunk.isEmpty()) break
            chunks += chunk
            total += chunk.size
            offset += chunk.size
        }
        val out = ByteArray(total)
        var pos = 0
        for (chunk in chunks) {
            chunk.copyInto(out, pos)
            pos += chunk.size
        }
        return out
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
