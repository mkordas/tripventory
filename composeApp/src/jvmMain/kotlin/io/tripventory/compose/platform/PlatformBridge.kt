package io.tripventory.compose

import androidx.compose.ui.graphics.asSkiaBitmap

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

actual fun initializePlatformWebBaseUrl(url: String?) = Unit

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { _, _, _ -> false }

@androidx.compose.runtime.Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    maxChars: Int?,
    asBase64: Boolean,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit = {
    val picker = javax.swing.JFileChooser()
    if (java.awt.GraphicsEnvironment.isHeadless() || picker.showOpenDialog(null) != javax.swing.JFileChooser.APPROVE_OPTION) {
        onPicked(null)
    } else {
        val file = picker.selectedFile
        onPicked(runCatching {
            if (file.length() > maxBytes) PickedTextFile(file.name, "", true)
            else {
                val bytes = file.readBytes()
                val value = if (asBase64) kotlin.io.encoding.Base64.encode(bytes) else bytes.decodeToString(throwOnInvalidSequence = true)
                if (!asBase64 && maxChars != null && value.length > maxChars) PickedTextFile(file.name, "", true)
                else PickedTextFile(file.name, value)
            }
        }.getOrNull())
    }
}

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? =
    org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes

@androidx.compose.runtime.Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean = { fileName, _, bytes, _ ->
    if (java.awt.GraphicsEnvironment.isHeadless()) {
        false
    } else {
        runCatching {
            val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val dialog = java.awt.FileDialog(null as java.awt.Frame?, safeName, java.awt.FileDialog.SAVE)
            dialog.file = safeName
            dialog.isVisible = true
            val dir = dialog.directory
            val chosen = dialog.file
            if (dir.isNullOrBlank() || chosen.isNullOrBlank()) {
                false
            } else {
                java.io.File(dir, chosen).writeBytes(bytes)
                true
            }
        }.getOrDefault(false)
    }
}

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

internal actual fun platformUsesWheelZoom(): Boolean = true

internal actual fun platformMotionExportBridge(): io.tripventory.compose.motion.export.PlatformMotionExportBridge =
    io.tripventory.compose.motion.export.PlatformMotionExportBridge(
        platform = io.tripventory.compose.motion.export.MotionExportPlatformTarget.DESKTOP,
        // Production desktop export requires TV-514 qualified adapter and TV-547 clearance; no cloud fallback.
        encoder = io.tripventory.compose.motion.export.UnsupportedLocalMotionEncoder(
            io.tripventory.compose.motion.export.MotionExportPlatformTarget.DESKTOP,
            io.tripventory.compose.motion.export.MotionExportUnavailableReason.CLEARANCE_PENDING,
        ),
        artifactStoreFactory = {
            runCatching {
                val base = java.nio.file.Paths.get(System.getProperty("user.home", "."), ".tripventory", "motion-artifacts")
                io.tripventory.compose.motion.artifacts.JvmMotionArtifactStore.open(base)
            }.getOrElse { io.tripventory.compose.motion.artifacts.UnsupportedMotionArtifactStore }
        },
        deviceId = "desktop-jvm",
    )
