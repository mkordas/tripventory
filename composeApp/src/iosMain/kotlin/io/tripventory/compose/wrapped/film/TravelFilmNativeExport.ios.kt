package io.tripventory.compose.wrapped.film

import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.motion.artifacts.IosMotionArtifactStore
import io.tripventory.compose.motion.export.*
import io.tripventory.shared.domain.wrapped.TravelFilmOutput
import kotlinx.cinterop.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import platform.Foundation.NSData
import platform.Foundation.create

internal actual fun travelFilmNativeExporter(): TravelFilmNativeExporter? {
    val host = IosMotionHost.host ?: return null
    val root = host.privateRoot() ?: return null
    return object : TravelFilmNativeExporter {
        override fun supports(output: TravelFilmOutput): Boolean =
            !output.motionBlur && host.supportsVideo(output.quality.width, output.quality.width * 16 / 9, output.fps)

        override suspend fun export(name: String, share: Boolean, current: () -> Boolean,
                                    createFrames: () -> TravelFilmNativeFrames, onHandoff: () -> Unit, progress: (Int) -> Unit): Boolean {
            if (!current() || !iosNativeRenderSlot.tryLock()) return false
            var dir: String? = null
            var handedOff = false
            try {
                if (!share && !IosMotionHost.awaitDelivery(host::requestSavePermission)) return false
                if (!current()) return false
                val scratch = IosMotionArtifactStore.scratchDirectory(root, "delivery")
                dir = scratch
                require(Regex("[a-zA-Z0-9_-]{1,120}[.]mp4").matches(name))
                val path = "$scratch/$name"
                return coroutineScope {
                    val renderJob = currentCoroutineContext()[Job] ?: error("No render job")
                    val reports = Channel<Int>(Channel.CONFLATED)
                    val watcher = launch {
                        // Only the main dispatcher reads account/projection state.
                        while (isActive) {
                            if (!current()) renderJob.cancel()
                            delay(100)
                        }
                    }
                    val reporter = launch { for (value in reports) progress(value) }
                    val result = try {
                        withContext(Dispatchers.Default) {
                            val frames = createFrames()
                            if (!supports(frames.output) || frames.count !in frames.output.profile.minFrames..frames.output.profile.maxFrames) return@withContext false
                            val source = NativeTravelFilmFrames(frames)
                            host.render(source, path, IosMotionRenderObserver({ renderJob.isActive }, { reports.trySend(it) })) == null
                        }
                    } finally {
                        reports.close()
                        watcher.cancel()
                        reporter.join()
                    }
                    if (!result || !current()) return@coroutineScope false
                    currentCoroutineContext().ensureActive()
                    IosMotionHost.awaitDelivery { observer ->
                        onHandoff()
                        handedOff = true
                        host.deliver(path, share, observer)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                return false
            } finally {
                try { if (!handedOff) dir?.let { IosMotionArtifactStore.removeDirectory(it) } } finally { iosNativeRenderSlot.unlock() }
            }
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
private class NativeTravelFilmFrames(private val source: TravelFilmNativeFrames) : IosMovieFrameSource {
    override val width = source.output.quality.width
    override val height = width * 16 / 9
    override val fps = source.output.fps
    override val count = source.count
    private val bitmap = ImageBitmap(width, height)
    private val pixels = IntArray(width * height)

    @Throws(Exception::class)
    override fun frame(index: Int): NSData {
        source.draw(index, bitmap)
        bitmap.readPixels(pixels)
        return pixels.usePinned { NSData.create(bytes = it.addressOf(0), length = pixels.size.toULong() * 4uL) }
    }
}
