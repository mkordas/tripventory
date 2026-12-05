package io.tripventory.compose.resources

import kotlinx.coroutines.runBlocking

internal actual fun readBundledResourceBytesSyncOrNull(path: String): ByteArray? =
    runBlocking { Res.readBytes(path) }
