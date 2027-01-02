package io.tripventory.compose.motion.export

import io.tripventory.compose.motion.artifacts.IosMotionArtifactStore
import io.tripventory.compose.motion.artifacts.MotionArtifactException
import io.tripventory.compose.motion.artifacts.MotionArtifactFailure
import io.tripventory.compose.motion.artifacts.artifactFailure
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlin.coroutines.resume

/** Thin Swift AVFoundation/Photos bridge. Only app-owned scratch paths pass to Swift. */
interface IosMotionNativeHost {
    fun supports(story: Boolean): Boolean
    fun render(source: IosMovieFrameSource, path: String, observer: IosMotionRenderObserver): String?
    fun supportsVideo(width: Int, height: Int, fps: Int): Boolean
    fun privateRoot(): String?
    fun requestSavePermission(observer: IosMotionDeliveryObserver)
    fun deliver(path: String, share: Boolean, observer: IosMotionDeliveryObserver)
}

class IosMotionRenderObserver internal constructor(
    private val active: () -> Boolean,
    private val report: (Int) -> Unit,
) {
    fun isActive(): Boolean = active()
    fun progress(percent: Int) = report(percent)
}

class IosMotionDeliveryObserver internal constructor(private val complete: (Boolean) -> Unit) {
    fun finished(success: Boolean) = complete(success)
}

object IosMotionHost {
    internal var host: IosMotionNativeHost? = null
        private set
    fun install(host: IosMotionNativeHost) { this.host = host }

    internal fun bridge(): PlatformMotionExportBridge {
        val installed = host
        val root = installed?.privateRoot()
        if (installed == null || root == null) return PlatformMotionExportBridge(
            MotionExportPlatformTarget.IOS,
            UnsupportedLocalMotionEncoder(MotionExportPlatformTarget.IOS, MotionExportUnavailableReason.STORAGE_UNAVAILABLE),
        )
        val profiles = MotionOutputProfile.allNative.filter { installed.supports(it.height == 3840) }
        return PlatformMotionExportBridge(
            platform = MotionExportPlatformTarget.IOS,
            encoder = IosNativeMotionEncoder(installed, root, profiles),
            artifactStoreFactory = { IosMotionArtifactStore(root) },
            deviceId = "ios-device",
            artifactLifecycleSupported = true,
            videoDelivery = MotionVideoDelivery { name, share, copyTo ->
                // Obtain add-only permission before staging any owner-authorized video.
                if (!share && !awaitDelivery(installed::requestSavePermission)) return@MotionVideoDelivery false
                if (!Regex("[a-zA-Z0-9_-]{1,120}[.]mp4").matches(name)) artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
                val dir = try {
                    IosMotionArtifactStore.scratchDirectory(root, "delivery")
                } catch (_: Exception) { artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE) }
                val path = "$dir/$name"
                var handedOff = false
                try {
                    IosMotionArtifactStore.createFile(path)
                    copyTo { bytes -> IosMotionArtifactStore.appendFile(path, bytes) }
                    currentCoroutineContext().ensureActive()
                    // No suspension between scoped copy completion and native handoff.
                    awaitDelivery { observer ->
                        handedOff = true
                        installed.deliver(path, share, observer)
                    }
                } catch (failure: MotionArtifactException) {
                    throw failure
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
                } finally {
                    if (!handedOff) {
                        try { IosMotionArtifactStore.removeDirectory(dir) }
                        catch (_: Exception) { artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE) }
                    }
                }
            },
        )
    }

    internal suspend fun awaitDelivery(start: (IosMotionDeliveryObserver) -> Unit): Boolean =
        suspendCancellableCoroutine { continuation ->
            if (continuation.isActive) start(IosMotionDeliveryObserver { success ->
                if (continuation.isActive) continuation.resume(success)
            })
        }
}

internal class IosNativeMotionEncoder(
    private val host: IosMotionNativeHost,
    private val root: String,
    profiles: List<MotionOutputProfile>,
) : MotionLocalEncoderPort {
    override val capability = MotionLocalEncoderCapability(
        MotionExportPlatformTarget.IOS,
        qualifiedTarget = false,
        clearanceGranted = false,
        encoderAvailable = profiles.isNotEmpty(),
        supportedProfiles = profiles,
        ownerRuntimeTrial = true,
        unsupportedReason = if (profiles.isEmpty()) MotionExportUnavailableReason.ENCODER_UNAVAILABLE else null,
    )

    override suspend fun encode(
        request: MotionLocalExportRequest,
        onProgress: (MotionLocalExportProgress) -> Unit,
        writeVideo: suspend (ByteArray) -> Unit,
        writePoster: suspend (ByteArray) -> Unit,
    ): MotionLocalEncodeOutcome {
        val count = request.outputFrames
        if (!capability.supportsProfile(request.profile) || count !in request.profile.minFrames..request.profile.maxFrames)
            return MotionLocalEncodeOutcome.Failed("unsupported_profile", false)
        if (!iosNativeRenderSlot.tryLock()) return MotionLocalEncodeOutcome.Failed("busy", true)
        val job = currentCoroutineContext()[Job] ?: error("No render job")
        var dir: String? = null
        try {
            val scratch = IosMotionArtifactStore.scratchDirectory(root, "render")
            dir = scratch
            return coroutineScope {
                val updates = kotlinx.coroutines.channels.Channel<Int>(kotlinx.coroutines.channels.Channel.CONFLATED)
                val ticker = launch {
                    for (percent in updates)
                        onProgress(MotionLocalExportProgress(percent * count / 100, count, MotionExportPhase.RENDERING))
                }
                val path = "$scratch/video.mp4"
                val frames = withContext(Dispatchers.Default) {
                    IosMotionFrames(request).also { source ->
                        val failure = host.render(source, path, IosMotionRenderObserver({ job.isActive }, { updates.trySend(it) }))
                        if (failure != null) {
                            if (!job.isActive) throw CancellationException()
                            throw IllegalStateException(failure)
                        }
                    }
                }
                updates.close()
                ticker.join()
                onProgress(MotionLocalExportProgress(count, count, MotionExportPhase.PUBLISHING))
                val size = IosMotionArtifactStore.fileSize(path)
                check(size in 1..480L * 1024 * 1024)
                val poster = frames.poster()
                check(poster.isNotEmpty())
                var offset = 0
                while (offset < poster.size) {
                    val end = minOf(poster.size, offset + CHUNK)
                    writePoster(poster.copyOfRange(offset, end))
                    offset = end
                }
                var read = 0L
                while (read < size) {
                    currentCoroutineContext().ensureActive()
                    val data = withContext(Dispatchers.Default) {
                        IosMotionArtifactStore.readFile(path, read, minOf(CHUNK.toLong(), size - read).toInt())
                    }
                    writeVideo(data)
                    read += data.size
                }
                MotionLocalEncodeOutcome.Succeeded(request.jobRevision)
            }
        } catch (failure: MotionArtifactException) {
            throw failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalArgumentException) {
            return MotionLocalEncodeOutcome.Failed("invalid_motion_input", false)
        } catch (_: Exception) {
            return MotionLocalEncodeOutcome.Failed("local_encode_failed", true)
        } finally {
            try { dir?.let { IosMotionArtifactStore.removeDirectory(it) } } finally { iosNativeRenderSlot.unlock() }
        }
    }

    companion object {
        private const val CHUNK = 512 * 1024
    }
}

internal val iosNativeRenderSlot = Mutex()
