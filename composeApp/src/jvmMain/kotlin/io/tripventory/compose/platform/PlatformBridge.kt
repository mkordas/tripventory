package io.tripventory.compose

// Native hosts keep the route in memory only (no address bar) and have no silent clipboard or download here: the UI shows
// the text instead. Platform-specific share sheets are a follow-up that needs a verified Android/iOS implementation.
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

actual fun platformCopyText(text: String): Boolean = false

actual fun platformSaveTextFile(fileName: String, mimeType: String, content: String): Boolean = false
