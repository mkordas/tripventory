package io.tripventory.compose

import androidx.compose.runtime.Composable
import platform.Foundation.NSString
import platform.Foundation.create
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSFileManager
import platform.Foundation.dataUsingEncoding
import platform.UIKit.UIActivityViewController
import platform.UIKit.UIApplication
import platform.UIKit.UIViewController
import platform.UIKit.popoverPresentationController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowScene
import kotlinx.cinterop.ExperimentalForeignApi

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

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
        val window = UIApplication.sharedApplication.connectedScenes
            .filterIsInstance<UIWindowScene>()
            .flatMap { it.windows.filterIsInstance<UIWindow>() }
            .firstOrNull { it.isKeyWindow() }
        var top: UIViewController? = window?.rootViewController
        while (top?.presentedViewController != null) top = top.presentedViewController
        val presenter = top ?: return@runCatching false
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
