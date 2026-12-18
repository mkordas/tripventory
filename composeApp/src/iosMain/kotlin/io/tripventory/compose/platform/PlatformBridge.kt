package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.graphics.asSkiaBitmap
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreLocation.CLLocation
import platform.CoreLocation.CLLocationManager
import platform.CoreLocation.CLLocationManagerDelegateProtocol
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedAlways
import platform.CoreLocation.kCLAuthorizationStatusAuthorizedWhenInUse
import platform.CoreLocation.kCLAuthorizationStatusDenied
import platform.CoreLocation.kCLAuthorizationStatusNotDetermined
import platform.CoreLocation.kCLAuthorizationStatusRestricted
import platform.CoreLocation.kCLLocationAccuracyNearestTenMeters
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSUUID
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Foundation.stringWithContentsOfURL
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
import kotlin.time.Clock

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

// Retained while a UIDocumentPickerViewController is presented (UIKit holds its delegate weakly).
private var activeDocumentPickerDelegate: NSObject? = null

// Retained until the one-shot request finishes because CLLocationManager holds its delegate weakly.
private var activeOneShotLocationDelegate: NSObject? = null

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

private fun topViewController(): UIViewController? {
    val window = UIApplication.sharedApplication.connectedScenes
        .filterIsInstance<UIWindowScene>()
        .flatMap { it.windows.filterIsInstance<UIWindow>() }
        .firstOrNull { it.isKeyWindow() }
    var top: UIViewController? = window?.rootViewController
    while (top?.presentedViewController != null) top = top.presentedViewController
    return top
}

/** Writes a temporary file and opens the iOS share sheet (Calendar, Mail, Files). */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { fileName, _, content ->
    runCatching {
        val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val path = NSTemporaryDirectory() + safeName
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
        val path = NSTemporaryDirectory() + safeName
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
        // Each batch gets its own folder; earlier batches are removed so repeated "save all" taps do not pile up.
        val root = NSTemporaryDirectory() + "wrapped-batch/"
        NSFileManager.defaultManager.removeItemAtPath(root, error = null)
        NSFileManager.defaultManager.createDirectoryAtPath(root, withIntermediateDirectories = true, attributes = null, error = null)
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
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit {
    val currentOnPicked by rememberUpdatedState(onPicked)
    return remember(acceptExtensions, maxBytes) {
        {
            val presenter = topViewController()
            if (presenter == null) {
                currentOnPicked(null)
            } else {
                val types = acceptExtensions.mapNotNull { UTType.typeWithFilenameExtension(it.trimStart('.')) }
                    .ifEmpty { listOf(UTTypeXML, UTTypeData) }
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

actual fun platformWebBaseUrl(): String? = null

@Composable
actual fun rememberOneShotLocation(): OneShotLocationRequest = remember {
    OneShotLocationRequest { onResult ->
        val delegate = OneShotLocationDelegate(onResult)
        activeOneShotLocationDelegate = delegate
        delegate.start()
    }
}

@OptIn(ExperimentalForeignApi::class)
private class OneShotLocationDelegate(
    private val onResult: (OneShotLocationResult) -> Unit,
) : NSObject(), CLLocationManagerDelegateProtocol {
    private val manager = CLLocationManager()

    init {
        manager.delegate = this
        manager.desiredAccuracy = kCLLocationAccuracyNearestTenMeters
    }

    fun start() {
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways ->
                manager.requestLocation()
            kCLAuthorizationStatusNotDetermined -> manager.requestWhenInUseAuthorization()
            else -> finish(OneShotLocationResult(error = DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED))
        }
    }

    override fun locationManagerDidChangeAuthorization(manager: CLLocationManager) {
        when (CLLocationManager.authorizationStatus()) {
            kCLAuthorizationStatusAuthorizedWhenInUse, kCLAuthorizationStatusAuthorizedAlways -> manager.requestLocation()
            kCLAuthorizationStatusNotDetermined -> Unit
            else -> finish(OneShotLocationResult(error = DeviceLocationError.IOS_LOCATION_ALWAYS_DENIED))
        }
    }

    override fun locationManager(manager: CLLocationManager, didUpdateLocations: List<*>) {
        val location = didUpdateLocations.filterIsInstance<CLLocation>().firstOrNull() ?: return
        if (location.horizontalAccuracy < 0.0) {
            finish(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
            return
        }
        val coordinate = location.coordinate.useContents { latitude to longitude }
        finish(
            OneShotLocationResult(
                sample = DeviceLocationSample(
                    clientSampleId = NSUUID().UUIDString,
                    recordedAt = Clock.System.now().toString(),
                    latitude = coordinate.first,
                    longitude = coordinate.second,
                    accuracyMeters = location.horizontalAccuracy,
                    altitudeMeters = location.altitude,
                    headingDegrees = location.course.takeIf { it >= 0.0 }?.rem(360.0),
                )
            )
        )
    }

    override fun locationManager(manager: CLLocationManager, didFailWithError: NSError) {
        finish(OneShotLocationResult(error = DeviceLocationError.GPS_PROVIDER_UNAVAILABLE))
    }

    private fun finish(result: OneShotLocationResult) {
        manager.stopUpdatingLocation()
        if (activeOneShotLocationDelegate === this) activeOneShotLocationDelegate = null
        onResult(result)
    }
}
