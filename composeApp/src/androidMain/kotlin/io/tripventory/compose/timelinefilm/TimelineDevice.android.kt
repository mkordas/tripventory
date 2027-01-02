package io.tripventory.compose.timelinefilm

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.platform.LocalContext
import io.tripventory.compose.motion.export.AndroidMotionEncoder
import io.tripventory.compose.motion.export.AndroidMotionHost
import io.tripventory.compose.motion.export.AndroidVideoDelivery
import io.tripventory.compose.motion.export.androidMotionCodecs
import io.tripventory.shared.domain.motion.MotionOutputProfile
import io.tripventory.shared.domain.timeline.TimelineLength
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File

private class AndroidTimelineSource(private val context: Context, private val uri: Uri) : TimelineSource {
    override val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: uri.lastPathSegment ?: ""
    override val bytes: Long = context.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null }
        ?: context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0
    override suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit) {
        val buffer = ByteArray(1 shl 18)
        val input = checkNotNull(context.contentResolver.openInputStream(uri))
        try {
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = withContext(Dispatchers.IO) { input.read(buffer) }
                if (size < 0) break
                onPiece(buffer, size)
            }
        } finally { input.close() }
    }
}

@Composable
internal actual fun rememberTimelineChooser(endings: List<String>, onChosen: (TimelineSource?) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onChosen)
    val context = LocalContext.current.applicationContext
    var pending by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<((TimelineSource?) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val callback = pending; pending = null
        callback?.invoke(uri?.let { runCatching { AndroidTimelineSource(context, it) }.getOrNull() })
    }
    // Some file apps know JSON only as a plain or unknown file.
    return remember(launcher) { { if (pending == null) { pending = current; try { launcher.launch(if (endings.size > 1) arrayOf("*/*") else arrayOf("application/json", "text/*", "application/octet-stream")) } catch (e: Throwable) { pending = null; throw e } } } }
}

private class AndroidTimelineVideo(private val context: Context, private val file: File) : TimelineVideo {
    override val bytes: Long = file.length()
    override val canShare = true
    private suspend fun deliver(name: String, share: Boolean, valid: () -> Boolean) = AndroidVideoDelivery(context).deliverGuarded(name, share, valid) { write ->
        file.inputStream().use { input ->
            val buffer = ByteArray(512 * 1024)
            while (true) { val size = input.read(buffer); if (size < 0) break; write(buffer.copyOf(size)) }
        }
    }
    override suspend fun save(name: String, valid: () -> Boolean) = deliver(name, false, valid)
    override suspend fun share(name: String, valid: () -> Boolean) = deliver(name, true, valid)
    override fun release() { file.delete() }
}

/** The encoder of the yearly film with the size and rate of this one. */
private class AndroidTimelineRecorder(private val context: Context) : TimelineRecorder {
    private val profile = MotionOutputProfile.timelineFilm(TimelineLength.RATE)
    private val folder = File(context.cacheDir, "timeline-film")
    private val encoder by lazy { AndroidMotionEncoder(context, androidMotionCodecs(listOf(profile))) }
    private fun target(): File {
        check(folder.isDirectory || folder.mkdirs())
        // Whatever a killed app left behind goes before a new film is made.
        folder.listFiles()?.filter { System.currentTimeMillis() - it.lastModified() > 3_600_000 }?.forEach { it.delete() }
        check(folder.usableSpace > 256L * 1024 * 1024)
        return File.createTempFile("film-", ".mp4", folder)
    }

    override suspend fun able(): Boolean {
        if (Build.VERSION.SDK_INT < 29 || !encoder.capability.canEncode) return false
        return try {
            val file = target()
            try {
                val picture = ImageBitmap(FILM_WIDTH, FILM_HEIGHT)
                encoder.encodeFile(profile, 2, file) { n ->
                    Canvas(picture).drawRect(0f, 0f, FILM_WIDTH.toFloat(), FILM_HEIGHT.toFloat(), Paint().apply { color = if (n == 0) Color.Black else Color.White })
                    picture
                }
                file.length() > 0
            } finally { file.delete() }
        } catch (e: CancellationException) { throw e } catch (_: Exception) { false }
    }

    override suspend fun record(frames: Int, draw: (Int, Canvas) -> Unit, progress: (Int) -> Unit): TimelineVideo {
        require(frames in profile.minFrames..profile.maxFrames)
        val file = target()
        var done = false
        try {
            val picture = ImageBitmap(FILM_WIDTH, FILM_HEIGHT)
            val canvas = Canvas(picture)
            var shown = -1
            encoder.encodeFile(profile, frames, file) { n ->
                // The system may stop an app in the background at any moment; an unfinished film is not kept.
                if (!AndroidMotionHost.foreground) throw IllegalStateException("Backgrounded")
                draw(n, canvas)
                val percent = (n + 1) * 100 / frames
                if (percent != shown) { shown = percent; withContext(Dispatchers.Main) { progress(percent) } }
                picture
            }
            done = true
            return AndroidTimelineVideo(context, file)
        } finally { if (!done) file.delete() }
    }
}

@Composable
internal actual fun rememberTimelineRecorder(): TimelineRecorder? {
    val context = LocalContext.current.applicationContext
    return remember(context) { if (Build.VERSION.SDK_INT >= 29) AndroidTimelineRecorder(context) else null }
}
