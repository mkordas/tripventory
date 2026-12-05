package io.tripventory.compose.resources

/**
 * Reads a bundled Compose Multiplatform resource from `composeResources/<path>`.
 * Works asynchronously on every platform (JVM, Android, iOS and Web/Wasm).
 */
internal suspend fun readBundledResourceBytes(path: String): ByteArray = Res.readBytes(path)

/**
 * Synchronous fallback for platforms with local bundled assets (JVM, Android, iOS).
 * Returns `null` on Web/Wasm where browser resource loading is strictly asynchronous.
 */
internal expect fun readBundledResourceBytesSyncOrNull(path: String): ByteArray?
