package io.tripventory.compose

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.util.UUID

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

internal actual fun platformNeedsOverviewSemanticsRebind(): Boolean = false
internal actual fun platformOverviewMirrorScrollActive(): Boolean? = null

internal actual fun platformOverviewMirrorNeedsRefresh(expectedShelfTop: Double, expectedShelfHeight: Double): Boolean? = false

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

actual suspend fun platformCopyTextConfirmed(text: String): Boolean? = null

@Composable
internal actual fun rememberSensitiveBookingClipboard(): ((String) -> Boolean)? {
    val context = LocalContext.current
    return remember(context) {
        { text: String ->
            runCatching {
                val manager = context.getSystemService(ClipboardManager::class.java)
                    ?: return@runCatching false
                val clip = ClipData.newPlainText("Booking code", text)
                clip.description.extras = PersistableBundle().apply {
                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
                manager.setPrimaryClip(clip)
                true
            }.getOrDefault(false)
        }
    }
}

private var configuredWebBaseUrl: String? = null

actual fun initializePlatformWebBaseUrl(url: String?) {
    configuredWebBaseUrl = url?.trim()?.takeIf(String::isNotEmpty)
}

/** Each handoff receives a new URI. Reusing the basename must never overwrite a previously granted file. */
private fun newShareDirectory(cacheDir: File): File {
    val root = File(cacheDir, "shared").apply { mkdirs() }
    // Keep a conservative handoff window; never reuse an old granted URI.
    runCatching {
        val now = System.currentTimeMillis()
        root.listFiles()?.filter {
            it.isDirectory && it.canonicalFile == File(root.canonicalFile, it.name) &&
                ShareCachePolicy.expired(it.name, it.lastModified(), now)
        }?.forEach { it.deleteRecursively() }
    }
    val directory = File(root, "export-${UUID.randomUUID()}")
    check(directory.mkdir()) { "Could not create isolated share cache directory" }
    return directory
}

/** Writes the file to the app cache and opens the system share sheet (calendar apps accept `text/calendar`). */
@Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { fileName: String, mimeType: String, content: String ->
            runCatching {
                val directory = newShareDirectory(context.cacheDir)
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

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? = runCatching {
    java.io.ByteArrayOutputStream().also { image.asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}.getOrNull()

/** Writes the bytes to the app cache and opens the system share sheet (it also offers saving to Files or Drive). */
@Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { fileName: String, mimeType: String, bytes: ByteArray, _: Boolean ->
            runCatching {
                val directory = newShareDirectory(context.cacheDir)
                val file = File(directory, fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")).apply { writeBytes(bytes) }
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = mimeType
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }
    }
}

/** Writes every file to the app cache and opens one system share sheet for all of them. */
@Composable
actual fun rememberSaveBinaryFiles(): (List<io.tripventory.compose.BinaryFile>, String, String) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { files: List<io.tripventory.compose.BinaryFile>, mimeType: String, _: String ->
            runCatching {
                if (files.isEmpty()) return@runCatching false
                val directory = newShareDirectory(context.cacheDir)
                val names = io.tripventory.compose.ZipArchive.uniqueNames(files.map { it.name.replace(Regex("[^A-Za-z0-9._-]"), "_") })
                val uris = ArrayList<android.net.Uri>(files.size)
                files.forEachIndexed { i, f ->
                    val file = File(directory, names[i]).apply { writeBytes(f.bytes) }
                    uris.add(FileProvider.getUriForFile(context, "${context.packageName}.files", file))
                }
                val send = Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                    type = mimeType
                    putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrDefault(false)
        }
    }
}

private const val MAX_OPEN_TEXT_CHARS = 5_000_000

/** Opens Android's Storage Access Framework document picker and reads the chosen file as UTF-8 text. */
@Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    maxChars: Int?,
    asBase64: Boolean,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val context = LocalContext.current
    val currentOnPicked by rememberUpdatedState(onPicked)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            currentOnPicked(null)
            return@rememberLauncherForActivityResult
        }
        val picked = runCatching {
            var displayName: String? = null
            var sizeBytes = -1L
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    displayName = cursor.getString(0)
                    sizeBytes = if (cursor.isNull(1)) -1L else cursor.getLong(1)
                }
            }
            val name = displayName ?: uri.lastPathSegment ?: "track.gpx"
            if (sizeBytes > maxBytes) return@runCatching PickedTextFile(name, "", tooLarge = true)
            if (maxChars != null || asBase64) {
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val buffer = ByteArray(8192)
                    val output = java.io.ByteArrayOutputStream()
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (output.size().toLong() + count > maxBytes) return@runCatching PickedTextFile(name, "", true)
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: return@runCatching null
                if (asBase64) return@runCatching PickedTextFile(name, kotlin.io.encoding.Base64.encode(bytes))
                if (bytes.exceedsTextLimit(requireNotNull(maxChars))) return@runCatching PickedTextFile(name, "", true)
                return@runCatching PickedTextFile(name, bytes.decodeToString(throwOnInvalidSequence = true))
            }
            val content = context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { reader ->
                val buffer = CharArray(MAX_OPEN_TEXT_CHARS + 1)
                var total = 0
                while (total < buffer.size) {
                    val read = reader.read(buffer, total, buffer.size - total)
                    if (read < 0) break
                    total += read
                }
                String(buffer, 0, total)
            } ?: return@runCatching null
            PickedTextFile(name, content)
        }.getOrNull()
        currentOnPicked(picked)
    }
    val mimeTypes = if (acceptExtensions.isEmpty()) arrayOf("*/*")
    else arrayOf("application/gpx+xml", "application/xml", "text/xml", "application/octet-stream", "*/*")
    return remember(launcher, acceptExtensions) {
        { launcher.launch(mimeTypes) }
    }
}

/** Opens a `geo:` link in the system chooser so the user picks any installed map app; falls back to Google Maps in a browser. */
@Composable
actual fun rememberOpenMapPoint(): (Double, Double, String) -> Boolean {
    val context = LocalContext.current
    return remember(context) {
        { latitude: Double, longitude: Double, label: String ->
            runCatching {
                val geo = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(MapLinks.geoUri(latitude, longitude, label)))
                context.startActivity(Intent.createChooser(geo, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            }.getOrElse {
                runCatching {
                    val web = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(MapLinks.googleMapsUrl(latitude, longitude)))
                    context.startActivity(web.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    true
                }.getOrDefault(false)
            }
        }
    }
}

actual fun platformWebBaseUrl(): String? = configuredWebBaseUrl

internal actual fun platformSupportsMouseTextSelection(): Boolean = false

internal actual fun platformUsesWheelZoom(): Boolean = false

internal actual fun platformMotionExportBridge(): io.tripventory.compose.motion.export.PlatformMotionExportBridge =
    io.tripventory.compose.motion.export.PlatformMotionExportBridge(
        platform = io.tripventory.compose.motion.export.MotionExportPlatformTarget.ANDROID,
        encoder = io.tripventory.compose.motion.export.UnsupportedLocalMotionEncoder(
            io.tripventory.compose.motion.export.MotionExportPlatformTarget.ANDROID,
            io.tripventory.compose.motion.export.MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY,
        ),
        deviceId = "android-device",
    )
