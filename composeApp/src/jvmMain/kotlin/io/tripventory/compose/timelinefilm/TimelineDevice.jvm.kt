package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import java.awt.GraphicsEnvironment
import java.io.File
import javax.swing.JFileChooser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** Reads a file of this computer. The tests and the reference films use it as well. */
internal class FileTimelineSource(private val file: File) : TimelineSource {
    override val bytes: Long = file.length()
    override suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit) = withContext(Dispatchers.IO) {
        file.inputStream().use { input ->
            val buffer = ByteArray(1 shl 18)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                onPiece(buffer, n)
            }
        }
    }
}

@Composable
internal actual fun rememberTimelineChooser(endings: List<String>, onChosen: (TimelineSource?) -> Unit): () -> Unit {
    val current by rememberUpdatedState(onChosen)
    return remember {
        {
            val callback = current
            val picker = JFileChooser()
            callback(if (GraphicsEnvironment.isHeadless() || picker.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) null else FileTimelineSource(picker.selectedFile))
        }
    }
}

/** The computer renders with the command of `MOTION_LOCAL_EXPORT.md`, which brings its own ffmpeg. */
@Composable
internal actual fun rememberTimelineRecorder(): TimelineRecorder? = null

@Composable
internal actual fun rememberTimelinePhotoChooser(onChosen: (List<TimelinePhotoFile>) -> Unit): (() -> Unit)? = null
