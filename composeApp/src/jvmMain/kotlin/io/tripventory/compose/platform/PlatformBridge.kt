package io.tripventory.compose

// Native hosts keep the route in memory only (no address bar).
private var memoryHash: String = ""

actual fun platformRouteHash(): String = memoryHash

actual fun platformSetRouteHash(hash: String) {
    memoryHash = hash
}

// Native apps copy through the Compose clipboard (see FlightDetailPage), not through a browser call.
actual fun platformCopyText(text: String): Boolean = false

@androidx.compose.runtime.Composable
actual fun rememberSaveTextFile(): (String, String, String) -> Boolean = { _, _, _ -> false }

@androidx.compose.runtime.Composable
actual fun rememberOpenTextFile(
    acceptExtensions: List<String>,
    onPicked: (PickedTextFile?) -> Unit
): () -> Unit = { onPicked(null) }
