package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.MotionArtifactStore
import io.tripventory.compose.motion.artifacts.UnsupportedMotionArtifactStore
import io.tripventory.shared.domain.motion.MotionJobRevision
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield

internal enum class MotionExportPlatformTarget { DESKTOP, WEB, ANDROID, IOS }

internal enum class MotionExportUnavailableReason {
    PLATFORM_VECTOR_ONLY,
    OWNER_NOT_AUTHORIZED,
    CLEARANCE_PENDING,
    ENCODER_UNAVAILABLE,
    STORAGE_UNAVAILABLE,
}

/**
 * Capability reported by a local encoder adapter (TV-515).
 *
 * Production export requires a qualified desktop target, TV-547 clearance, and an installed adapter (TV-514).
 * Audio is always disabled (silent H.264 MP4 only) and profiles never auto-downgrade from 4K/60.
 */
internal data class MotionLocalEncoderCapability(
    val platform: MotionExportPlatformTarget,
    val qualifiedTarget: Boolean,
    val clearanceGranted: Boolean,
    val encoderAvailable: Boolean,
    val supportedProfiles: List<MotionOutputProfile>,
    val audioSupported: Boolean = false,
    val syntheticOnly: Boolean = false,
    val unsupportedReason: MotionExportUnavailableReason? = null,
    // Explicit iOS product-owner trial; not a claim of physical qualification or clearance.
    val ownerRuntimeTrial: Boolean = false,
) {
    val isDesktop: Boolean get() = platform == MotionExportPlatformTarget.DESKTOP
    val isMobile: Boolean
        get() = platform == MotionExportPlatformTarget.ANDROID || platform == MotionExportPlatformTarget.IOS

    /**
     * True when this platform participates in explicit local export (TV-552). Mobile participates only when its
     * per-platform activation (qualified target + clearance + installed encoder) is on; otherwise it stays vector-only.
     */
    val supportsLocalExport: Boolean
        get() = isDesktop || (isMobile && (qualifiedTarget && clearanceGranted ||
            platform == MotionExportPlatformTarget.IOS && ownerRuntimeTrial) && encoderAvailable)

    /** True when this adapter can execute an explicit local render (production cleared, or synthetic UI test adapter). */
    val canEncode: Boolean
        get() = supportsLocalExport && (qualifiedTarget && clearanceGranted ||
            platform == MotionExportPlatformTarget.IOS && ownerRuntimeTrial) && encoderAvailable && supportedProfiles.isNotEmpty()

    fun supportsProfile(profile: MotionOutputProfile): Boolean =
        canEncode && profile.silent && supportedProfiles.any {
            it.id == profile.id && it.width == profile.width && it.height == profile.height && it.fps == profile.fps
        }
}

/**
 * Honest device resource estimate for a local 4K/60 silent render.
 * Figures reflect measured streaming bounds (TV-540) without claiming a speed SLA.
 */
internal data class MotionResourceEstimate(
    val profile: MotionOutputProfile,
    val outputFrames: Int,
    val singleFrameRgbaMiB: Int,
    val estimatedPeakMemoryMiB: Int,
    val estimatedDiskScratchMiB: Int,
    val silentVideoOnly: Boolean = true,
) {
    companion object {
        private const val BYTES_PER_PIXEL_RGBA = 4L
        private const val BYTES_PER_MIB = 1024L * 1024L

        fun forProfile(profile: MotionOutputProfile, outputFrames: Int): MotionResourceEstimate {
            val frameBytes = profile.width.toLong() * profile.height.toLong() * BYTES_PER_PIXEL_RGBA
            val frameMiB = ((frameBytes + BYTES_PER_MIB - 1) / BYTES_PER_MIB).toInt()
            // Measured TV-540 streaming bounds: reusable RGBA buffer + encoder working set (~1.4-1.5 GiB peak).
            val peakMemMiB = if (profile.height >= 3840) 1450 else 1550
            val scratchMiB = if (outputFrames > 1800) 128 else 64
            return MotionResourceEstimate(
                profile = profile,
                outputFrames = outputFrames,
                singleFrameRgbaMiB = frameMiB,
                estimatedPeakMemoryMiB = peakMemMiB,
                estimatedDiskScratchMiB = scratchMiB,
                silentVideoOnly = true,
            )
        }
    }
}

internal enum class MotionExportPhase { PREPARING, RENDERING, PUBLISHING }

internal data class MotionLocalExportProgress(
    val encodedFrames: Int,
    val totalFrames: Int,
    val phase: MotionExportPhase,
) {
    val fraction: Float
        get() = if (totalFrames <= 0) 0f else (encodedFrames.toFloat() / totalFrames).coerceIn(0f, 1f)
}

/** Exact server-authorized revision plus device-local profile, renderer and legacy-resampling pin. */
internal data class MotionLocalExportRequest(
    val authorizedRevision: AuthorizedMotionRevision,
    val profile: MotionOutputProfile,
    val outputFrames: Int,
    val acceptLegacyResample: Boolean,
    val rendererVersion: String,
    val localExportPin: String,
    val jobRevision: MotionJobRevision,
)

internal sealed interface MotionLocalEncodeOutcome {
    data class Succeeded(val validatedRevision: MotionJobRevision) : MotionLocalEncodeOutcome
    data object Cancelled : MotionLocalEncodeOutcome
    data class Failed(val code: String, val retryable: Boolean) : MotionLocalEncodeOutcome
}

/** Shared local encoder port; TV-514 supplies the desktop adapter, tests supply [FakeLocalMotionEncoder]. */
internal interface MotionLocalEncoderPort {
    val capability: MotionLocalEncoderCapability

    suspend fun encode(
        request: MotionLocalExportRequest,
        onProgress: (MotionLocalExportProgress) -> Unit,
        writeVideo: suspend (ByteArray) -> Unit,
        writePoster: suspend (ByteArray) -> Unit,
    ): MotionLocalEncodeOutcome
}

internal class UnsupportedLocalMotionEncoder(
    platform: MotionExportPlatformTarget,
    reason: MotionExportUnavailableReason,
) : MotionLocalEncoderPort {
    override val capability: MotionLocalEncoderCapability = MotionLocalEncoderCapability(
        platform = platform,
        qualifiedTarget = false,
        clearanceGranted = false,
        encoderAvailable = false,
        supportedProfiles = emptyList(),
        audioSupported = false,
        syntheticOnly = false,
        unsupportedReason = reason,
    )

    override suspend fun encode(
        request: MotionLocalExportRequest,
        onProgress: (MotionLocalExportProgress) -> Unit,
        writeVideo: suspend (ByteArray) -> Unit,
        writePoster: suspend (ByteArray) -> Unit,
    ): MotionLocalEncodeOutcome = MotionLocalEncodeOutcome.Failed(
        code = capability.unsupportedReason?.name ?: "UNSUPPORTED",
        retryable = false,
    )
}

/**
 * Deterministic fake adapter for UI and integration tests only.
 * Writes synthetic non-empty MP4/poster bytes and reports bounded frame progress.
 */
internal class FakeLocalMotionEncoder(
    override val capability: MotionLocalEncoderCapability = defaultDesktopTestCapability(),
    private val steps: Int = 4,
    private val failBeforeSuccess: Int = 0,
    private val failureCode: String = "ENCODER_IO_ERROR",
    private val failureRetryable: Boolean = true,
    private val onStep: (suspend (step: Int) -> Unit)? = null,
) : MotionLocalEncoderPort {
    private var attempts = 0
    val encodeCalls: Int get() = attempts
    var lastRequest: MotionLocalExportRequest? = null
        private set

    override suspend fun encode(
        request: MotionLocalExportRequest,
        onProgress: (MotionLocalExportProgress) -> Unit,
        writeVideo: suspend (ByteArray) -> Unit,
        writePoster: suspend (ByteArray) -> Unit,
    ): MotionLocalEncodeOutcome {
        if (!capability.supportsProfile(request.profile)) {
            return MotionLocalEncodeOutcome.Failed("UNSUPPORTED_PROFILE", retryable = false)
        }
        attempts++
        lastRequest = request
        val total = request.outputFrames.coerceAtLeast(1)
        val count = steps.coerceAtLeast(1)
        return try {
            onProgress(MotionLocalExportProgress(0, total, MotionExportPhase.PREPARING))
            for (step in 1..count) {
                currentCoroutineContext().ensureActive()
                onStep?.invoke(step)
                yield()
                val encoded = ((step.toLong() * total) / count).toInt().coerceAtMost(total)
                onProgress(MotionLocalExportProgress(encoded, total, MotionExportPhase.RENDERING))
            }
            if (attempts <= failBeforeSuccess) {
                return MotionLocalEncodeOutcome.Failed(failureCode, retryable = failureRetryable)
            }
            onProgress(MotionLocalExportProgress(total, total, MotionExportPhase.PUBLISHING))
            val header = "FAKE-MP4|${request.profile.width}x${request.profile.height}|${request.profile.fps}fps|silent|${request.localExportPin}\n"
            writeVideo(header.encodeToByteArray())
            writePoster("FAKE-PNG|${request.authorizedRevision.manifestHash}".encodeToByteArray())
            MotionLocalEncodeOutcome.Succeeded(request.jobRevision)
        } catch (_: CancellationException) {
            MotionLocalEncodeOutcome.Cancelled
        }
    }

    companion object {
        /** Synthetic qualified mobile adapter for tests. Production Android/iOS keep activation flags off until TV-553/554. */
        fun mobileTestCapability(
            platform: MotionExportPlatformTarget = MotionExportPlatformTarget.ANDROID,
            qualifiedTarget: Boolean = true,
            clearanceGranted: Boolean = true,
            encoderAvailable: Boolean = true,
        ): MotionLocalEncoderCapability {
            require(platform == MotionExportPlatformTarget.ANDROID || platform == MotionExportPlatformTarget.IOS)
            return MotionLocalEncoderCapability(
                platform = platform,
                qualifiedTarget = qualifiedTarget,
                clearanceGranted = clearanceGranted,
                encoderAvailable = encoderAvailable,
                supportedProfiles = if (qualifiedTarget && clearanceGranted && encoderAvailable) MotionOutputProfile.allNative else emptyList(),
                audioSupported = false,
                syntheticOnly = true,
            )
        }

        fun defaultDesktopTestCapability(
            qualifiedTarget: Boolean = true,
            clearanceGranted: Boolean = true,
            encoderAvailable: Boolean = true,
            unsupportedReason: MotionExportUnavailableReason? = null,
        ): MotionLocalEncoderCapability = MotionLocalEncoderCapability(
            platform = MotionExportPlatformTarget.DESKTOP,
            qualifiedTarget = qualifiedTarget,
            clearanceGranted = clearanceGranted,
            encoderAvailable = encoderAvailable,
            supportedProfiles = if (qualifiedTarget && clearanceGranted && encoderAvailable) MotionOutputProfile.allNative else emptyList(),
            audioSupported = false,
            syntheticOnly = true,
            unsupportedReason = unsupportedReason,
        )
    }
}

/** Platform-supplied local desktop export bridge (no cloud fallback). */
internal data class PlatformMotionExportBridge(
    val platform: MotionExportPlatformTarget,
    val encoder: MotionLocalEncoderPort,
    val artifactStoreFactory: () -> MotionArtifactStore = { UnsupportedMotionArtifactStore },
    val deviceId: String = "local-device",
    // Native bridges that have ever supported export must keep storage cleanup available even when
    // encoder qualification/clearance is withdrawn. A temporarily failing factory must not clear tombstones.
    val artifactLifecycleSupported: Boolean = platform == MotionExportPlatformTarget.DESKTOP,
    val videoDelivery: MotionVideoDelivery? = null,
) {
    init {
        require(!encoder.capability.supportsLocalExport || artifactLifecycleSupported) {
            "Local export requires independent artifact cleanup"
        }
    }
}

/** The host keeps the copy private until copyTo returns, then publishes on the caller's dispatcher. */
internal fun interface MotionVideoDelivery {
    suspend fun deliver(fileName: String, share: Boolean, copyTo: suspend (suspend (ByteArray) -> Unit) -> Unit): Boolean
}
