package io.tripventory.compose.autopilot

import android.os.Environment
import android.os.StatFs

actual object PlatformStorageProbe {
    actual fun availableBytes(): Long? = runCatching {
        val stat = StatFs(Environment.getDataDirectory().path)
        stat.availableBytes.takeIf { it > 0L }
    }.getOrNull()
}
