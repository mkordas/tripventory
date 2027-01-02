package io.tripventory.compose.timelinefilm

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import io.tripventory.shared.domain.timeline.TimelineExif
import io.tripventory.shared.domain.timeline.TimelinePhotos
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class AndroidTimelinePhoto(private val context: Context, private val uri: Uri) : TimelinePhotoFile {
    private fun open() = checkNotNull(context.contentResolver.openInputStream(uri))

    override suspend fun head(): ByteArray = withContext(Dispatchers.IO) {
        open().use { input ->
            val buffer = ByteArray(256 * 1024); var size = 0
            while (size < buffer.size) { val n = input.read(buffer, size, buffer.size - size); if (n < 0) break; size += n }
            buffer.copyOf(size)
        }
    }

    override suspend fun picture(longest: Int): ImageBitmap? {
        val turn = TimelineExif.read(head()).turn
        return withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            open().use { BitmapFactory.decodeStream(it, null, bounds) }
            val long = maxOf(bounds.outWidth, bounds.outHeight)
            if (long <= 0) return@withContext null
            val options = BitmapFactory.Options().apply { inSampleSize = Integer.highestOneBit((long / longest).coerceAtLeast(1)) }
            val raw = open().use { BitmapFactory.decodeStream(it, null, options) } ?: return@withContext null
            val scale = (longest.toFloat() / maxOf(raw.width, raw.height)).coerceAtMost(1f)
            val matrix = Matrix().apply {
                postScale(scale, scale)
                if (turn == 2 || turn == 4 || turn == 5 || turn == 7) postScale(-1f, 1f)
                when (turn) { 3, 4 -> postRotate(180f); 6, 7 -> postRotate(90f); 5, 8 -> postRotate(270f) }
            }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true).also { if (it !== raw) raw.recycle() }.asImageBitmap()
        }
    }
}

@Composable
internal actual fun rememberTimelinePhotoChooser(onChosen: (List<TimelinePhotoFile>) -> Unit): (() -> Unit)? {
    val current by rememberUpdatedState(onChosen)
    val context = LocalContext.current.applicationContext
    var pending by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf<((List<TimelinePhotoFile>) -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(TimelinePhotos.MOST)) { uris ->
        val callback = pending; pending = null; callback?.invoke(uris.map { AndroidTimelinePhoto(context, it) })
    }
    return remember(launcher) { { if (pending == null) { pending = current; try { launcher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) } catch (e: Throwable) { pending = null; throw e } } } }
}
