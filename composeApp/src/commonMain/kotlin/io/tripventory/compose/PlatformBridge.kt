package io.tripventory.compose

/** The address fragment of the running app (`#/flights`), or an empty string where the platform has no address bar. */
expect fun platformRouteHash(): String

internal expect fun platformNeedsOverviewSemanticsRebind(): Boolean
/** True for a live native browser scroll container; null during attachment. Read only. */
internal expect fun platformOverviewMirrorScrollActive(): Boolean?

/** Read-only check of the browser scroll mirror: null when it has not yet settled. */
internal expect fun platformOverviewMirrorNeedsRefresh(expectedShelfTop: Double, expectedShelfHeight: Double): Boolean?

/** Puts [hash] in the address bar as a new history entry so Back works and a refresh returns to the same screen. */
expect fun platformSetRouteHash(hash: String)

/** Copies [text] with the browser's own clipboard call; false where there is none (native apps use the Compose clipboard). */
expect fun platformCopyText(text: String): Boolean

/** Use selectable text on pointer-driven Web and keep hold-to-copy on touch devices. */
internal expect fun platformSupportsMouseTextSelection(): Boolean

/** Primary zoom instruction for this client. Both gestures remain available on hybrid devices. */
internal expect fun platformUsesWheelZoom(): Boolean

/**
 * Returns the action that hands [content] to the user as a file: a browser download on the web, the system share sheet on
 * Android and iOS (so it can go to a calendar app, mail or Files). False when nothing could take it.
 */
@androidx.compose.runtime.Composable
expect fun rememberSaveTextFile(): (String, String, String) -> Boolean

/** A text file chosen by the user through the platform's file picker. */
data class PickedTextFile(val name: String, val content: String, val tooLarge: Boolean = false)

/**
 * Returns the action that opens the platform file picker (HTML file input on the web, Storage Access Framework on Android,
 * UIDocumentPicker on iOS) and passes the chosen UTF-8 text file to [onPicked], or null on cancel/error.
 *
 * A file larger than [maxBytes] is never read: [onPicked] gets a [PickedTextFile] with `tooLarge = true` and empty content.
 * [maxChars] optionally limits UTF-16 units before decoding UTF-8 input.
 * [asBase64] returns raw bytes encoded as Base64, bypassing text decoding and [maxChars].
 */
@androidx.compose.runtime.Composable
expect fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    maxBytes: Long = Long.MAX_VALUE,
    maxChars: Int? = null,
    asBase64: Boolean = false,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit

/** Encodes [image] as a PNG file, or null where the platform cannot. */
expect fun encodePng(image: androidx.compose.ui.graphics.ImageBitmap): ByteArray?

/**
 * Returns the action that hands binary [bytes] (for example a PNG) to the user: a browser download on the web, the system share sheet on
 * Android and iOS. With `share = true` a browser that supports the Web Share API for files opens its share sheet instead of downloading.
 * False when nothing could take it.
 */
@androidx.compose.runtime.Composable
expect fun rememberSaveBinaryFile(): (fileName: String, mimeType: String, bytes: ByteArray, share: Boolean) -> Boolean

/**
 * Returns the action that hands several [files] to the user in one go: one ZIP named [archiveName] as a browser download on the web,
 * one multi-file share sheet on Android and iOS. False when nothing could take them.
 */
@androidx.compose.runtime.Composable
expect fun rememberSaveBinaryFiles(): (files: List<BinaryFile>, mimeType: String, archiveName: String) -> Boolean

/**
 * Returns the action that shows an exact point in a map app: the system app chooser on Android, Apple Maps on iOS, Google Maps in
 * a new tab on the web. Arguments are latitude, longitude and a label for the pin; the result is false when nothing could open it.
 */
@androidx.compose.runtime.Composable
expect fun rememberOpenMapPoint(): (latitude: Double, longitude: Double, label: String) -> Boolean

/**
 * The web origin a shared link is built on (`https://host`), or null where the app has no web address (Android and iOS until a
 * build-config web base URL exists), in which case only the PNG share is offered (TV-376).
 */
expect fun platformWebBaseUrl(): String?

/** Supplies a native host's build-config web origin; empty and null values keep PNG sharing only. */
expect fun initializePlatformWebBaseUrl(url: String?)

/** Browser-confirmed clipboard write; null means use the native Compose clipboard. */
expect suspend fun platformCopyTextConfirmed(text: String): Boolean?

/** Optional native writer that marks a private booking code as sensitive in the system clipboard. */
@androidx.compose.runtime.Composable
internal expect fun rememberSensitiveBookingClipboard(): ((String) -> Boolean)?

/** Platform local desktop motion export capability and artifact store bridge (TV-515; no cloud fallback). */
internal expect fun platformMotionExportBridge(): io.tripventory.compose.motion.export.PlatformMotionExportBridge
