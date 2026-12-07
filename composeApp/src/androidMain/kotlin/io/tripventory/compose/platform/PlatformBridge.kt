package io.tripventory.compose

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

/** Writes the file to the app cache and opens the system share sheet (calendar apps accept `text/calendar`). */
@Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { fileName: String, mimeType: String, content: String ->
            runCatching {
                val directory = File(context.cacheDir, "shared").apply { mkdirs() }
                val file = File(directory, fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")).apply { writeText(content) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                val chooser = Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(chooser)
                true
            }.getOrDefault(false)
        }
    }
}
