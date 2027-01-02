package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import io.tripventory.compose.motion.artifacts.IosMotionArtifactStore
import io.tripventory.compose.motion.export.IosMotionHost
import io.tripventory.compose.motion.export.IosMotionNativeHost
import io.tripventory.compose.motion.export.IosMotionRenderObserver
import io.tripventory.compose.motion.export.IosMovieFrameSource
import io.tripventory.compose.motion.export.iosNativeRenderSlot
import io.tripventory.shared.domain.timeline.TimelineLength
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.create

@OptIn(ExperimentalForeignApi::class)
private class TimelineMovieFrames(override val count: Int, private val draw: (Int, Canvas) -> Unit) : IosMovieFrameSource {
    override val width = FILM_WIDTH
    override val height = FILM_HEIGHT
    override val fps = TimelineLength.RATE
    override val durationLimitSeconds = TimelineLength.LONG.seconds
    private val bitmap = ImageBitmap(width, height)
    private val canvas = Canvas(bitmap)
    private val pixels = IntArray(width * height)

    @Throws(Exception::class)
    override fun frame(index: Int): NSData {
        draw(index, canvas)
        bitmap.readPixels(pixels)
        return pixels.usePinned { NSData.create(bytes = it.addressOf(0), length = pixels.size.toULong() * 4uL) }
    }
}

/** The film stands in a private folder of the app until the page is done with it. Photos and the share sheet get a copy. */
private class IosTimelineVideo(private val host: IosMotionNativeHost, private val root: String, private val folder: String) : TimelineVideo {
    private val path = "$folder/film.mp4"
    override val bytes: Long = IosMotionArtifactStore.fileSize(path)
    override val canShare = true
    override suspend fun save(name: String, valid: () -> Boolean): Boolean = valid() && IosMotionHost.awaitDelivery(host::requestSavePermission) && valid() && deliver(name, false, valid)
    override suspend fun share(name: String, valid: () -> Boolean): Boolean = deliver(name, true, valid)
    override fun release() { runCatching { IosMotionArtifactStore.removeDirectory(folder) } }

    @OptIn(ExperimentalForeignApi::class)
    private suspend fun deliver(name: String, share: Boolean, valid: () -> Boolean): Boolean {
        if (!valid()) return false
        val place = IosMotionArtifactStore.scratchDirectory(root, "delivery")
        var handedOff = false
        try {
            val copy = "$place/$name"
            if (!withContext(Dispatchers.Default) { NSFileManager.defaultManager.copyItemAtPath(path, copy, null) }) return false
            currentCoroutineContext().ensureActive()
            if (!valid()) return false
            return IosMotionHost.awaitDelivery { observer ->
                if (!valid()) observer.finished(false) else { handedOff = true; host.deliver(copy, share, observer) }
            }
        } finally { if (!handedOff) runCatching { IosMotionArtifactStore.removeDirectory(place) } }
    }
}

/** AVFoundation writes the film and reads every picture of it back before it is handed over, as for the other films. */
private class IosTimelineRecorder(private val host: IosMotionNativeHost, private val root: String) : TimelineRecorder {
    override suspend fun able(): Boolean = withContext(Dispatchers.Default) { host.supportsVideo(FILM_WIDTH, FILM_HEIGHT, TimelineLength.RATE) }

    override suspend fun record(frames: Int, draw: (Int, Canvas) -> Unit, progress: (Int) -> Unit): TimelineVideo {
        require(frames in 1..TimelineLength.LONG.seconds * TimelineLength.RATE)
        // The phone paints one film at a time, whichever part of the app asked for it.
        check(iosNativeRenderSlot.tryLock()) { "Busy" }
        var folder: String? = null
        var done = false
        try {
            val place = IosMotionArtifactStore.scratchDirectory(root, "render").also { folder = it }
            coroutineScope {
                val job = checkNotNull(currentCoroutineContext()[Job])
                val reports = Channel<Int>(Channel.CONFLATED)
                val reporter = launch { for (percent in reports) progress(percent) }
                val failure = try {
                    withContext(Dispatchers.Default) { host.render(TimelineMovieFrames(frames, draw), "$place/film.mp4", IosMotionRenderObserver({ job.isActive }, { reports.trySend(it) })) }
                } finally { reports.close() }
                reporter.join()
                currentCoroutineContext().ensureActive()
                if (failure != null) throw IllegalStateException(failure)
            }
            done = true
            return IosTimelineVideo(host, root, place)
        } catch (e: CancellationException) { throw e } finally {
            try { if (!done) folder?.let(IosMotionArtifactStore::removeDirectory) } finally { iosNativeRenderSlot.unlock() }
        }
    }
}

@Composable
internal actual fun rememberTimelineRecorder(): TimelineRecorder? = remember {
    val host = IosMotionHost.host
    val root = host?.privateRoot()
    if (host == null || root == null) null else IosTimelineRecorder(host, root)
}
