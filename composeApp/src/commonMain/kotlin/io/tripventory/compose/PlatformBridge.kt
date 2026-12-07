package io.tripventory.compose

/** The address fragment of the running app (`#/flights`), or an empty string where the platform has no address bar. */
expect fun platformRouteHash(): String

/** Puts [hash] in the address bar as a new history entry so Back works and a refresh returns to the same screen. */
expect fun platformSetRouteHash(hash: String)

/** Copies [text] to the system clipboard; false when the platform cannot do it silently (the UI then shows the text to copy). */
expect fun platformCopyText(text: String): Boolean

/** Saves [content] as a file the user can open (a browser download); false where the platform has no such action. */
expect fun platformSaveTextFile(fileName: String, mimeType: String, content: String): Boolean
