package io.tripventory.compose.motion.export

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.MediaStore
import androidx.core.content.FileProvider
import io.tripventory.compose.newShareDirectory
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import java.io.OutputStream

/** Files stay private until the controller has checked the final chunk and current account. */
internal class AndroidVideoDelivery(private val context: Context) : MotionVideoDelivery {
    override suspend fun deliver(
        fileName: String, share: Boolean, copyTo: suspend (suspend (ByteArray) -> Unit) -> Unit,
    ): Boolean = deliverGuarded(fileName, share, { true }, copyTo)

    internal suspend fun deliverGuarded(
        fileName: String, share: Boolean, valid: () -> Boolean, copyTo: suspend (suspend (ByteArray) -> Unit) -> Unit,
    ): Boolean {
        fun permitted() = AndroidMotionHost.foreground && valid()
        if (!permitted()) return false
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        suspend fun copy(stream: OutputStream) {
            stream.use {
                copyTo { bytes ->
                    if (!permitted()) throw CancellationException("Delivery revoked")
                    withContext(Dispatchers.IO) { stream.write(bytes) }
                    currentCoroutineContext().ensureActive()
                    if (!permitted()) throw CancellationException("Delivery revoked")
                }
            }
            if (!permitted()) throw CancellationException("Delivery revoked")
        }
        var published = false
        try {
            if (share) {
                val dir = newShareDirectory(context.cacheDir)
                try {
                    val file = File(dir, safeName)
                    copy(file.outputStream())
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    val send = Intent(Intent.ACTION_SEND).apply {
                        type = "video/mp4"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    currentCoroutineContext().ensureActive()
                    if (!permitted()) return false
                    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    published = true
                } finally {
                    if (!published) dir.deleteRecursively()
                }
            } else {
                val resolver = context.contentResolver
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, safeName)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values) ?: return false
                try {
                    copy(resolver.openOutputStream(uri) ?: return false)
                    values.clear()
                    values.put(MediaStore.Video.Media.IS_PENDING, 0)
                    currentCoroutineContext().ensureActive()
                    if (!permitted()) return false
                    published = resolver.update(uri, values, null, null) == 1
                } finally {
                    if (!published) resolver.delete(uri, null, null)
                }
            }
            return published
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: IOException) {
            return false
        } catch (_: RuntimeException) {
            return false
        }
    }
}
