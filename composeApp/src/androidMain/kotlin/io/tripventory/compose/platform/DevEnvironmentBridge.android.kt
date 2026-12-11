package io.tripventory.compose

actual fun platformIsDevEnvironment(): Boolean {
    val url = platformApiBaseUrl()
    return url.contains("127.0.0.1") || url.contains("localhost") || url.contains("10.0.2.2")
}

actual fun platformReloadPage() = Unit

actual fun platformSubscribeDevEvents(
    url: String,
    onMessage: (String) -> Unit,
    onDisconnected: () -> Unit
): () -> Unit = {}
