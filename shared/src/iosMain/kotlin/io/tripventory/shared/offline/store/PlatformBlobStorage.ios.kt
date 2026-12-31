@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSError
import platform.Foundation.NSFileManager
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.create
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile

/** One file per key under Application Support (app-private, excluded from nothing the user manages). */
actual class PlatformBlobStorage actual constructor(private val name: String) : OfflineCacheStorage {
    private var directory: String? = null

    actual var onDeferredFailure: ((key: String, reason: String) -> Unit)? = null

    actual suspend fun open(): Boolean {
        val base = NSFileManager.defaultManager.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask)
            .firstOrNull()?.let { (it as? NSURL)?.path } ?: return false
        val dir = "$base/$name"
        val ok = NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        if (ok) {
            directory = dir
            if (name == MAP_REGION_STORE) {
                NSURL.fileURLWithPath(dir, isDirectory = true).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)
            }
        }
        return ok
    }

    private fun path(key: String): String? =
        directory?.let { "$it/${key.encodeToByteArray().joinToString("") { b -> (b.toInt() and 0xff).toString(16).padStart(2, '0') }}.blob" }

    actual override suspend fun awaitPersistence() = Unit

    actual override fun getStringOrNull(key: String): String? {
        val file = path(key) ?: return null
        if (!NSFileManager.defaultManager.fileExistsAtPath(file)) return null
        return NSString.stringWithContentsOfFile(file, NSUTF8StringEncoding, null)
    }

    actual override fun putString(key: String, value: String) {
        val file = path(key) ?: error("Offline storage is not open")
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            // atomically = true writes a temp file and renames it, so a crash never leaves a half-written value.
            val ok = NSString.create(string = value).writeToFile(file, true, NSUTF8StringEncoding, error.ptr)
            if (!ok) {
                val reason = error.value?.localizedDescription ?: "write failed"
                throw RuntimeException(if (error.value?.code == 640L) "quota: $reason" else reason)
            }
        }
    }

    actual override fun remove(key: String) {
        path(key)?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
    }
}
