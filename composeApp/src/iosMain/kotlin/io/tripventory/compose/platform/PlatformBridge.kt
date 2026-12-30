package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.dataWithContentsOfURL
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.readBytes
import platform.Foundation.NSDate
import platform.Foundation.NSFileModificationDate
import platform.Foundation.NSFileType
import platform.Foundation.NSFileTypeDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.stringWithContentsOfURL
import platform.Foundation.timeIntervalSince1970
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIDocumentPickerDelegateProtocol
import platform.UIKit.UIDocumentPickerViewController
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import platform.UIKit.popoverPresentationController
import platform.UniformTypeIdentifiers.UTType
import platform.UniformTypeIdentifiers.UTTypeData
import platform.UniformTypeIdentifiers.UTTypeXML
import platform.darwin.NSObject

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

// Retained while a UIDocumentPickerViewController is presented (UIKit holds its delegate weakly).
private var activeDocumentPickerDelegate: NSObject? = null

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

private var configuredWebBaseUrl: String? = null

actual fun initializePlatformWebBaseUrl(url: String?) {
    configuredWebBaseUrl = url?.trim()?.takeIf(String::isNotEmpty)
}

private fun topViewController(): UIViewController? {
    val window = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { it.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
    var top: UIViewController? = window?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}

/** Distinct temp directory per share sheet; never replace a file another sheet may still read. */
@OptIn(ExperimentalForeignApi::class)
private fun newShareDirectory(): String? {
    val root = NSTemporaryDirectory()
    val manager = NSFileManager.defaultManager
    runCatching {
        val now = (NSDate().timeIntervalSince1970 * 1000).toLong()
        manager.contentsOfDirectoryAtPath(root, error = null)?.filterIsInstance<String>()?.forEach { name ->
            if (!name.startsWith("export-")) return@forEach
            val path = root + name
            val attributes = manager.attributesOfItemAtPath(path, error = null) ?: return@forEach
            val modified = attributes[NSFileModificationDate] as? NSDate ?: return@forEach
            if (attributes[NSFileType] == NSFileTypeDirectory &&
                ShareCachePolicy.expired(name, (modified.timeIntervalSince1970 * 1000).toLong(), now)
            ) manager.removeItemAtPath(path, error = null)
        }
    }
    val path = root + "export-" + NSUUID().UUIDString + "/"
    return path.takeIf { NSFileManager.defaultManager.createDirectoryAtPath(it, withIntermediateDirectories = false, attributes = null, error = null) }
}

/** Writes a temporary file and opens the iOS share sheet (Calendar, Mail, Files). */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { fileName, _, content ->
    runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val path = (newShareDirectory() ?: return@runCatching false) + safeName
        val data = NSString.create(string = content).dataUsingEncoding(NSUTF8StringEncoding)
        val written = NSFileManager.defaultManager.createFileAtPath(path, contents = data, attributes = null)
        if (!written) return@runCatching false
        val presenter = topViewController() ?: return@runCatching false
        val sheet = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null)
        // iPad needs an anchor for the popover.
        sheet.popoverPresentationController?.apply {
            sourceView = presenter.view
            sourceRect = presenter.view.bounds
            permittedArrowDirections = 0uL
        }
        presenter.presentViewController(sheet, animated = true, completion = null)
        true
    }.getOrDefault(false)
}

actual fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray? =
    org.jetbrains.skia.Image.makeFromBitmap(image.asSkiaBitmap()).encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)?.bytes

/** Writes a temporary file and opens the iOS share sheet (Photos, Files, Messages, Mail). */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberSaveBinaryFile(): (String, String, ByteArray, Boolean) -> Boolean = { fileName, _, bytes, _ ->
    runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val path = (newShareDirectory() ?: return@runCatching false) + safeName
        val data = bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = bytes.size.toULong()) }
        if (!NSFileManager.defaultManager.createFileAtPath(path, contents = data, attributes = null)) return@runCatching false
        val presenter = topViewController() ?: return@runCatching false
        val sheet = UIActivityViewController(activityItems = listOf(NSURL.fileURLWithPath(path)), applicationActivities = null)
        sheet.popoverPresentationController?.apply {
            sourceView = presenter.view
            sourceRect = presenter.view.bounds
            permittedArrowDirections = 0uL
        }
        presenter.presentViewController(sheet, animated = true, completion = null)
        true
    }.getOrDefault(false)
}

/** Writes temporary files and opens one iOS share sheet for all of them. */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberSaveBinaryFiles(): (List<io.tripventory.compose.BinaryFile>, String, String) -> Boolean = { files, _, _ ->
    runCatching {
        if (files.isEmpty()) return@runCatching false
        val names = io.tripventory.compose.ZipArchive.uniqueNames(files.map { it.name.replace(Regex("[^A-Za-z0-9._-]"), "_") })
        // Do not remove another share sheet's files while its receiving app may still read them.
        val root = newShareDirectory() ?: return@runCatching false
        val urls = files.mapIndexed { i, f ->
            val path = root + names[i]
            val data = f.bytes.usePinned { NSData.create(bytes = it.addressOf(0), length = f.bytes.size.toULong()) }
            if (!NSFileManager.defaultManager.createFileAtPath(path, contents = data, attributes = null)) return@runCatching false
            NSURL.fileURLWithPath(path)
        }
        val presenter = topViewController() ?: return@runCatching false
        val sheet = UIActivityViewController(activityItems = urls, applicationActivities = null)
        sheet.popoverPresentationController?.apply {
            sourceView = presenter.view
            sourceRect = presenter.view.bounds
            permittedArrowDirections = 0uL
        }
        presenter.presentViewController(sheet, animated = true, completion = null)
        true
    }.getOrDefault(false)
}

/** Opens the iOS document picker (Files / iCloud Drive) and reads the chosen file as UTF-8 text. */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long,
    maxChars: Int?,
    asBase64: Boolean,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val currentOnPicked by rememberUpdatedState(onPicked)
    return remember(acceptExtensions, maxBytes, maxChars, asBase64) {
        {
            val presenter = topViewController()
            if (presenter == null) {
                currentOnPicked(null)
            } else {
                val types = acceptExtensions.mapNotNull { UTType.typeWithFilenameExtension(it.trimStart('.')) }
                    .ifEmpty { listOf(UTTypeXML, UTTypeData) }.let { if (asBase64) it + UTTypeData else it }
                val picker = UIDocumentPickerViewController(forOpeningContentTypes = types, asCopy = true)
                picker.allowsMultipleSelection = false
                val delegate = object : NSObject(), UIDocumentPickerDelegateProtocol {
                    override fun documentPicker(
                        controller: UIDocumentPickerViewController,
                        didPickDocumentsAtURLs: List<*>
                    ) {
                        activeDocumentPickerDelegate = null
                        val url = didPickDocumentsAtURLs.firstOrNull() as? NSURL
                        val picked = url?.let { fileUrl ->
                            val accessed = fileUrl.startAccessingSecurityScopedResource()
                            try {
                                val byteCount = fileUrl.path?.let { path ->
                                    (NSFileManager.defaultManager.attributesOfItemAtPath(path, null)?.get(NSFileSize) as? NSNumber)?.longLongValue
                                }
                                if (byteCount != null && byteCount > maxBytes) {
                                    return@let PickedTextFile(fileUrl.lastPathComponent ?: "track.gpx", "", tooLarge = true)
                                }
                                if (maxChars != null || asBase64) {
                                    val name = fileUrl.lastPathComponent ?: "track.gpx"
                                    val data = NSData.dataWithContentsOfURL(fileUrl) ?: return@let null
                                    if (data.length > maxBytes.toULong()) return@let PickedTextFile(name, "", true)
                                    val bytes = data.bytes?.reinterpret<ByteVar>()?.readBytes(data.length.toInt()) ?: byteArrayOf()
                                    if (asBase64) return@let PickedTextFile(name, kotlin.io.encoding.Base64.encode(bytes))
                                    if (bytes.exceedsTextLimit(requireNotNull(maxChars))) return@let PickedTextFile(name, "", true)
                                    val text = runCatching { bytes.decodeToString(throwOnInvalidSequence = true) }
                                        .getOrNull() ?: return@let null
                                    return@let PickedTextFile(name, text)
                                }
                                val content = NSString.stringWithContentsOfURL(fileUrl, NSUTF8StringEncoding, null)
                                    ?: return@let null
                                PickedTextFile(fileUrl.lastPathComponent ?: "track.gpx", content)
                            } finally {
                                if (accessed) fileUrl.stopAccessingSecurityScopedResource()
                            }
                        }
                        currentOnPicked(picked)
                    }

                    override fun documentPickerWasCancelled(controller: UIDocumentPickerViewController) {
                        activeDocumentPickerDelegate = null
                        currentOnPicked(null)
                    }
                }
                activeDocumentPickerDelegate = delegate
                picker.delegate = delegate
                presenter.presentViewController(picker, animated = true, completion = null)
            }
        }
    }
}

/** Opens the point in Apple Maps (the system maps app on iOS). */
@Composable
actual fun rememberOpenMapPoint(): (Double, Double, String) -> Boolean {
    val uriHandler = androidx.compose.ui.platform.LocalUriHandler.current
    return remember(uriHandler) {
        { latitude: Double, longitude: Double, label: String ->
            runCatching { uriHandler.openUri(MapLinks.appleMapsUrl(latitude, longitude, label)) }.isSuccess
        }
    }
}

actual fun platformWebBaseUrl(): String? = configuredWebBaseUrl

@androidx.compose.runtime.Composable
internal actual fun rememberSensitiveBookingClipboard(): ((String) -> Boolean)? = null

internal actual fun platformSupportsMouseTextSelection(): Boolean = false

internal actual fun platformUsesWheelZoom(): Boolean = false

internal actual fun platformMotionExportBridge(): io.tripventory.compose.motion.export.PlatformMotionExportBridge =
    io.tripventory.compose.motion.export.PlatformMotionExportBridge(
        platform = io.tripventory.compose.motion.export.MotionExportPlatformTarget.IOS,
        encoder = io.tripventory.compose.motion.export.UnsupportedLocalMotionEncoder(
            io.tripventory.compose.motion.export.MotionExportPlatformTarget.IOS,
            io.tripventory.compose.motion.export.MotionExportUnavailableReason.PLATFORM_VECTOR_ONLY,
        ),
        deviceId = "ios-device",
    )
