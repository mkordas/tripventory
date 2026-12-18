package io.tripventory.compose

import android.content.Intent
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Looper
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import java.io.File
import java.time.Instant
import java.util.UUID
import java.util.function.Consumer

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
                val directory = File(context.cacheDir, "shared").apply { mkdirs() }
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
                val directory = File(context.cacheDir, "shared").apply { mkdirs() }
                // Drop the files of earlier batches so repeated "save all" taps do not pile up in the cache.
                directory.listFiles()?.forEach { it.delete() }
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

actual fun platformWebBaseUrl(): String? = null

@Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest {
    val context = LocalContext.current
    var pendingResult by remember { mutableStateOf<((OneShotLocationResult) -> Unit)?>(null) }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val result = pendingResult
        if (result == null) return@rememberLauncherForActivityResult
        if (grants.values.any { it }) {
            readOneShotAndroidLocation(context, result)
        } else {
            pendingResult = null
            result(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
        }
    }
    return remember(context, permissionLauncher) {
        OneShotLocationRequest { onResult ->
            pendingResult = onResult
            val fineGranted = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            val coarseGranted = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
            if (fineGranted || coarseGranted) {
                readOneShotAndroidLocation(context, onResult)
            } else {
                permissionLauncher.launch(
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                )
            }
        }
    }
}

private fun readOneShotAndroidLocation(
    context: Context,
    onResult: (OneShotLocationResult) -> Unit,
) {
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    val provider = manager
        ?.getProviders(enabledOnly = true)
        ?.firstOrNull { it == LocationManager.FUSED_PROVIDER || it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
    if (manager == null || provider == null) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
        return
    }
    try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            manager.getCurrentLocation(provider, null, context.mainExecutor, Consumer<Location?> { location ->
                onResult(location?.toOneShotResult() ?: OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            })
        } else {
            @Suppress("DEPRECATION")
            manager.requestSingleUpdate(provider, LocationListener { location ->
                onResult(location.toOneShotResult())
            }, Looper.getMainLooper())
        }
    } catch (error: SecurityException) {
        onResult(OneShotLocationResult(error = DeviceLocationError.LOCATION_PERMISSION_REVOKED))
    } catch (error: Exception) {
        onResult(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
    }
}

private fun Location.toOneShotResult(): OneShotLocationResult = OneShotLocationResult(
    sample = DeviceLocationSample(
        clientSampleId = UUID.randomUUID().toString(),
        recordedAt = Instant.ofEpochMilli(time).toString(),
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracy.toDouble(),
        altitudeMeters = altitude.takeIf { it != 0.0 },
        headingDegrees = bearing.takeIf { it >= 0.0 }?.rem(360.0),
    )
)
