package io.tripventory.compose.autopilot

import java.io.File

actual object PlatformStorageProbe {
    actual fun availableBytes(): Long? =
        runCatching { File(System.getProperty("java.io.tmpdir") ?: ".").usableSpace.takeIf { it > 0L } }.getOrNull()
}
