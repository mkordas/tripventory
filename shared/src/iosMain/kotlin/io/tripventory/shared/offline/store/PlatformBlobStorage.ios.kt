@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class, kotlinx.cinterop.BetaInteropApi::class)

package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import kotlinx.cinterop.ObjCObjectVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSDataWritingAtomic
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
import platform.posix.memcpy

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

    actual override fun getBytesOrNull(key: String): ByteArray? {
        val data = path(key)?.let(NSFileManager.defaultManager::contentsAtPath) ?: return null
        val bytes = ByteArray(data.length.toInt())
        if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length) }
        return bytes
    }

    actual override fun putString(key: String, value: String) = putBytes(key, value.encodeToByteArray())

    actual override fun putBytes(key: String, value: ByteArray) {
        val file = path(key) ?: error("Offline storage is not open")
        val data = if (value.isEmpty()) NSData()
        else value.usePinned { NSData.create(bytes = it.addressOf(0), length = value.size.toULong()) }
        memScoped {
            val error = alloc<ObjCObjectVar<NSError?>>()
            // Atomic: writes a temp file and renames it, so a crash never leaves a half-written value.
            val ok = data.writeToFile(file, NSDataWritingAtomic, error.ptr)
            if (!ok) {
                val reason = error.value?.localizedDescription ?: "write failed"
                throw RuntimeException(if (error.value?.code == 640L) "quota: $reason" else reason)
            }
        }
    }

    actual override suspend fun getStringStrict(key: String): String? {
        check(name == MAP_REGION_STORE) { "Strict read is scoped to map regions" }
        val dir = checkNotNull(directory) { "Map region storage is not open" }
        val file = checkNotNull(path(key))
        val names = checkNotNull(NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null)) {
            "Cannot enumerate map region storage"
        }
        if (file.substringAfterLast('/') !in names) return null
        return checkNotNull(NSString.stringWithContentsOfFile(file, NSUTF8StringEncoding, null)) {
            "Cannot read map region entry"
        }
    }

    override suspend fun confirmAbsent(keys: Set<String>): Boolean {
        check(name == MAP_REGION_STORE) { "Strict read is scoped to map regions" }
        val dir = checkNotNull(directory) { "Map region storage is not open" }
        val names = checkNotNull(NSFileManager.defaultManager.contentsOfDirectoryAtPath(dir, null)) {
            "Cannot enumerate map region storage"
        }.toHashSet()
        return keys.none { key -> checkNotNull(path(key)).substringAfterLast('/') in names }
    }

    actual override suspend fun eraseDedicatedStore() {
        check(name == MAP_REGION_STORE) { "Strict erase is scoped to map regions" }
        val dir = checkNotNull(directory) { "Map region storage is not open" }
        val manager = NSFileManager.defaultManager
        if (manager.fileExistsAtPath(dir)) {
            check(manager.removeItemAtPath(dir, null)) { "Cannot erase map region storage" }
        }
        check(!manager.fileExistsAtPath(dir)) { "Map region storage remains on device" }
        check(manager.createDirectoryAtPath(dir, true, null, null)) { "Cannot recreate map region storage" }
        check(NSURL.fileURLWithPath(dir, isDirectory = true).setResourceValue(true, NSURLIsExcludedFromBackupKey, null)) {
            "Cannot exclude map region storage from backup"
        }
    }

    actual override fun remove(key: String) {
        path(key)?.let { NSFileManager.defaultManager.removeItemAtPath(it, null) }
    }
}

internal actual fun platformMapRegionEpochKnown(): Boolean = false
