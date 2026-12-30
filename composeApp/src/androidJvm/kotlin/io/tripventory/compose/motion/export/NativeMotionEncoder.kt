package io.tripventory.compose.motion.export

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import io.tripventory.shared.domain.motion.MotionFactValidator
import io.tripventory.shared.domain.motion.MotionOutputProfile
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import java.io.File
import kotlin.coroutines.ContinuationInterceptor

/** One bounded job per process. Controller callbacks stay on their original dispatcher. */
internal abstract class NativeMotionEncoder(
    final override val capability: MotionLocalEncoderCapability,
    private val scratch: File,
) : MotionLocalEncoderPort {
    protected abstract fun measurer(): TextMeasurer
    protected abstract suspend fun encodeFile(
        profile: MotionOutputProfile,
        count: Int,
        target: File,
        render: suspend (Int) -> ImageBitmap,
    )

    final override suspend fun encode(
        request: MotionLocalExportRequest,
        onProgress: (MotionLocalExportProgress) -> Unit,
        writeVideo: suspend (ByteArray) -> Unit,
        writePoster: suspend (ByteArray) -> Unit,
    ): MotionLocalEncodeOutcome {
        val profile = request.profile
        val count = request.outputFrames
        if (!capability.canEncode || profile !in capability.supportedProfiles || profile !in MotionOutputProfile.allNative ||
            count !in profile.minFrames..profile.maxFrames
        ) return MotionLocalEncodeOutcome.Failed("unsupported_profile", false)
        val caller = currentCoroutineContext()[ContinuationInterceptor] ?: Dispatchers.Default
        if (!slot.tryLock()) return MotionLocalEncodeOutcome.Failed("busy", true)
        try {
            return withContext(Dispatchers.IO) {
                val facts = MotionFactValidator.decodeCanonical(requireNotNull(request.authorizedRevision.canonicalFacts))
                val frames = MotionShareFrames(request, facts, measurer(), FontFamily.Default, count / 2, false,
                    fullFrame = capability.platform == MotionExportPlatformTarget.ANDROID)
                check(scratch.isDirectory || scratch.mkdirs())
                check(scratch.usableSpace >= 512L * 1024 * 1024)
                val target = java.nio.file.Files.createTempFile(scratch.toPath(), "wrapped-", ".mp4").toFile()
                try {
                    val bitmap = ImageBitmap(profile.width, profile.height)
                    var next = 0
                    var poster: ByteArray? = null
                    encodeFile(profile, count, target) { n ->
                        currentCoroutineContext().ensureActive()
                        check(n == next++ && n < count)
                        frames.render(n, bitmap)?.let { poster = it.coverPng }
                        if (n % 15 == 0) withContext(caller) {
                            onProgress(MotionLocalExportProgress(n, count, MotionExportPhase.RENDERING))
                        }
                        bitmap
                    }
                    check(next == count && target.length() in 1..MAX_VIDEO_BYTES)
                    withContext(caller) {
                        onProgress(MotionLocalExportProgress(count, count, MotionExportPhase.PUBLISHING))
                        writePoster(checkNotNull(poster).also { check(it.isNotEmpty()) })
                    }
                    target.inputStream().use { input ->
                        val buffer = ByteArray(512 * 1024)
                        while (true) {
                            val size = input.read(buffer)
                            if (size < 0) break
                            withContext(caller) { writeVideo(buffer.copyOf(size)) }
                        }
                    }
                    MotionLocalEncodeOutcome.Succeeded(request.jobRevision)
                } finally {
                    check(target.delete() || !target.exists())
                }
            }
        } catch (failure: io.tripventory.compose.motion.artifacts.MotionArtifactException) {
            throw failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IllegalArgumentException) {
            return MotionLocalEncodeOutcome.Failed("invalid_motion_input", false)
        } catch (_: Exception) {
            return MotionLocalEncodeOutcome.Failed("local_encode_failed", true)
        } finally {
            slot.unlock()
        }
    }

    companion object {
        const val MAX_VIDEO_BYTES = 480L * 1024 * 1024
        private val slot = Mutex()
    }
}
