package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import java.io.File
import java.io.IOException
import java.util.Base64

/** One file per key under an app-private directory. Writes go to a temp file and are renamed into place. */
actual class PlatformBlobStorage actual constructor(private val name: String) : OfflineCacheStorage {
    private val directory: File? get() = rootDirectory?.let { File(it, name) }
    actual suspend fun open(): Boolean = directory?.let(::openDirectory) ?: false


    actual var onDeferredFailure: ((key: String, reason: String) -> Unit)? = null

    private fun openDirectory(dir: File): Boolean {
        if (!(dir.isDirectory || dir.mkdirs())) return false
        dir.listFiles { f -> f.name.endsWith(TMP) }?.forEach { it.delete() } // leftovers from an interrupted write
        return true
    }

    private fun file(key: String): File? =
        directoryOrNull()?.let { File(it, Base64.getUrlEncoder().withoutPadding().encodeToString(key.toByteArray()) + EXT) }

    private fun directoryOrNull(): File? = directory

    actual override suspend fun awaitPersistence() = Unit

    actual override fun getStringOrNull(key: String): String? =
        getBytesOrNull(key)?.toString(Charsets.UTF_8)

    actual override fun getBytesOrNull(key: String): ByteArray? =
        file(key)?.takeIf { it.isFile }?.readBytes()

    actual override fun putString(key: String, value: String) = putBytes(key, value.toByteArray(Charsets.UTF_8))

    actual override fun putBytes(key: String, value: ByteArray) {
        val target = file(key) ?: throw IOException("Offline storage is not open")
        val temp = File(target.parentFile, target.name + TMP)
        try {
            temp.writeBytes(value)
            if (!temp.renameTo(target)) {
                target.delete()
                if (!temp.renameTo(target)) throw IOException("Could not replace offline file")
            }
        } catch (error: IOException) {
            temp.delete()
            // "No space left on device" is how a full disk is reported.
            throw if (error.message?.contains("space", ignoreCase = true) == true) IOException("quota: ${error.message}") else error
        }
    }

    actual override suspend fun getStringStrict(key: String): String? {
        check(name == MAP_REGION_STORE) { "Strict read is scoped to map regions" }
        val target = checkNotNull(file(key)) { "Map region storage is not open" }
        val names = checkNotNull(target.parentFile?.list()) { "Cannot enumerate map region storage" }
        if (target.name !in names) return null
        return target.readText(Charsets.UTF_8)
    }

    override suspend fun confirmAbsent(keys: Set<String>): Boolean {
        check(name == MAP_REGION_STORE) { "Strict read is scoped to map regions" }
        val dir = checkNotNull(directoryOrNull()) { "Map region storage is not open" }
        val names = checkNotNull(dir.list()) { "Cannot enumerate map region storage" }.toHashSet()
        return keys.none { key -> checkNotNull(file(key)).name in names }
    }

    actual override suspend fun eraseDedicatedStore() {
        check(name == MAP_REGION_STORE) { "Strict erase is scoped to map regions" }
        val dir = checkNotNull(directoryOrNull()) { "Map region storage is not open" }
        val children = checkNotNull(dir.listFiles()) { "Cannot enumerate map region storage" }
        children.forEach { check(it.deleteRecursively()) { "Cannot erase map region entry" } }
        check(dir.listFiles()?.isEmpty() == true) { "Map region storage is not empty" }
    }

    actual override fun remove(key: String) {
        file(key)?.delete()
    }

    companion object {
        /** Set once by the Android host (for example `filesDir`) before the first [open]. */
        @Volatile
        var rootDirectory: File? = null
        private const val EXT = ".blob"
        private const val TMP = ".tmp"
    }
}

internal actual fun platformMapRegionEpochKnown(): Boolean = false
