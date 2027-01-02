package io.tripventory.compose.timelinefilm

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.ImageBitmap

/** A file the person chose. It is read from the start to the end in pieces, as often as needed, and never as a whole. */
internal interface TimelineSource {
    /** Only to tell the format from its ending. It is never shown, sent or kept. */
    val name: String get() = ""
    val bytes: Long
    /** Hands over pieces; the array is used again for the next one. Cancelling the coroutine stops the reading. */
    suspend fun read(onPiece: suspend (ByteArray, Int) -> Unit)
}

/** The whole of a file that is known to be small, for the importer of the other formats. */
internal suspend fun TimelineSource.all(): ByteArray {
    val whole = ByteArray(bytes.toInt()); var at = 0
    read { piece, size -> piece.copyInto(whole, at, 0, size); at += size }
    check(at == whole.size)
    return whole
}

/** Opens the system's chooser for files of any size. Null when the person changed their mind or the file cannot be opened. */
@Composable
internal expect fun rememberTimelineChooser(endings: List<String> = listOf("json"), onChosen: (TimelineSource?) -> Unit): () -> Unit

/** A finished film on this device. Saving and sharing the same film again costs nothing. */
internal interface TimelineVideo {
    val bytes: Long
    /** A share sheet that takes files. */
    val canShare: Boolean
    /** Both answer false when nothing was handed over. */
    suspend fun save(name: String, valid: () -> Boolean): Boolean
    suspend fun share(name: String, valid: () -> Boolean): Boolean
    /** Gives the memory or the temporary file back. */
    fun release()
}

/** Makes a silent H.264 film of 1080 x 1920 at 30 frames a second on this device. Nothing is uploaded, and there is no smaller substitute. */
internal interface TimelineRecorder {
    /** Encodes two small trial pictures with the real settings. A name in a list of codecs is not taken for an answer. */
    suspend fun able(): Boolean
    /** [draw] fills the whole picture of a frame. Only a few pictures wait for the encoder at a time; cancelling removes everything unfinished. */
    suspend fun record(frames: Int, draw: (Int, Canvas) -> Unit, progress: (Int) -> Unit): TimelineVideo
}

/** Null where the app has no encoder yet. */
@Composable
internal expect fun rememberTimelineRecorder(): TimelineRecorder?

internal const val FILM_WIDTH = 1080
internal const val FILM_HEIGHT = 1920
/** Enough for sharp type on a moving map; a minute stays near 60 MB. */
internal const val FILM_BITRATE = 8_000_000

/** One photo the person picked. Only its first bytes and a smaller upright picture are ever read into the app. */
internal interface TimelinePhotoFile {
    suspend fun head(): ByteArray
    /** Upright, with its longer side at most [longest]. Null when the device cannot read the format. */
    suspend fun picture(longest: Int): ImageBitmap?
}

/** Opens the system's picker for single photos, never the whole gallery. Null where the app has no such picker yet. */
@Composable
internal expect fun rememberTimelinePhotoChooser(onChosen: (List<TimelinePhotoFile>) -> Unit): (() -> Unit)?

/** The gesture, not a later callback, owns the original session and history. */
@Composable
internal fun guardedTimelineChooser(
    desk: TimelineDesk, sessionCurrent: () -> Boolean,
    chooser: @Composable ((TimelineSource?) -> Unit) -> (() -> Unit),
    onChosen: (TimelineSource) -> Unit,
): () -> Unit {
    var mounted by remember { mutableStateOf(true) }
    var pending by remember { mutableStateOf<(() -> Boolean)?>(null) }
    DisposableEffect(Unit) { onDispose { mounted = false; pending = null } }
    val choose = chooser { source ->
        val valid = pending; pending = null
        if (source != null && valid?.invoke() == true) onChosen(source)
    }
    return {
        if (mounted && pending == null && sessionCurrent()) {
            val stamp = desk.generationStamp
            pending = { mounted && sessionCurrent() && desk.generationStamp == stamp }
            try { choose() } catch (e: Throwable) { pending = null; throw e }
        }
    }
}
