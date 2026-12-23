package io.tripventory.compose

import androidx.compose.ui.graphics.asSkiaBitmap

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

actual suspend fun platformCopyTextConfirmed(text: String): Boolean? = null

actual fun initializePlatformWebBaseUrl(url: String?) = Unit

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { _, _, _ -> false }

@androidx.compose.runtime.Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit = { onPicked(null) }

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? =
    org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes

@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean = { _, _, _, _ -> false }

@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFiles(): (List<io.tripventory.compose.BinaryFile>, String, String) -> Boolean = { _, _, _ -> false }

@androidx.compose.runtime.Composable
actual fun rememberOpenMapPoint(): (Double, Double, String) -> Boolean {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    return androidx.compose.runtime.remember(uriHandler) {
        { latitude: Double, longitude: Double, _: String ->
            runCatching { uriHandler.openUri(io.tripventory.compose.MapLinks.googleMapsUrl(latitude, longitude)) }.isSuccess
        }
    }
}

actual fun platformWebBaseUrl(): String? = null

@androidx.compose.runtime.Composable
internal actual fun rememberSensitiveBookingClipboard(): ((String) -> Boolean)? = null

internal actual fun platformSupportsMouseTextSelection(): Boolean = false
