@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.tripventory.compose.explore.map

import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

internal actual val platformOfflineChoiceFence: OfflineChoiceFence = object : OfflineChoiceFence {
    private fun path(): String? {
        val dir = NSFileManager.defaultManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask)
            .firstOrNull()?.let { (it as? NSURL)?.path } ?: return null
        if (!NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)) return null
        return "$dir/tripventory-map-choice-fence"
    }
    override fun read(): String? = path()?.let { NSString.stringWithContentsOfFile(it, NSUTF8StringEncoding, null) }
    override fun write(token: String): Boolean = path()?.let {
        NSString.create(string = token).writeToFile(it, true, NSUTF8StringEncoding, null)
    } == true
}
