package io.tripventory.compose

/** The address fragment of the running app (`#/flights`), or an empty string where the platform has no address bar. */
expect fun platformRouteHash(): String

/** Puts [hash] in the address bar as a new history entry so Back works and a refresh returns to the same screen. */
expect fun platformSetRouteHash(hash: String)

/** Copies [text] with the browser's own clipboard call; false where there is none (native apps use the Compose clipboard). */
expect fun platformCopyText(text: String): Boolean

/**
 * Returns the action that hands [content] to the user as a file: a browser download on the web, the system share sheet on
 * Android and iOS (so it can go to a calendar app, mail or Files). False when nothing could take it.
 */
@androidx.compose.runtime.Composable
expect fun rememberSaveTextFile(): (fileName: String, mimeType: String, content: String) -> Boolean
