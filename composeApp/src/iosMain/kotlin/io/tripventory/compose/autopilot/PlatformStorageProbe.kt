package io.tripventory.compose.autopilot

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSystemFreeSize
import platform.Foundation.NSHomeDirectory
import platform.Foundation.NSNumber

actual object PlatformStorageProbe {
    @OptIn(ExperimentalForeignApi::class)
    actual fun availableBytes(): Long? = runCatching {
        val attrs = NSFileManager.defaultManager.attributesOfFileSystemForPath(NSHomeDirectory(), null)
        (attrs?.get(NSFileSystemFreeSize) as? NSNumber)?.longValue?.takeIf { it > 0L }
    }.getOrNull()
}
