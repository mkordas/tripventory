package io.tripventory.shared.offline.store

import io.tripventory.shared.offline.OfflineCacheStorage
import java.io.File
import java.io.IOException
import java.util.Base64

/** One file per key under an app-private directory. Writes go to a temp file and are renamed into place. */
actual class PlatformBlobStorage actual constructor(private val name: String) : OfflineCacheStorage {
    private val directory: File by lazy {
        File(System.getProperty("tripventory.offline.dir") ?: (System.getProperty("user.home") + "/.tripventory/offline"), name)
    }
    actual suspend fun open(): Boolean = openDirectory(directory)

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
        file(key)?.takeIf { it.isFile }?.readText(Charsets.UTF_8)

    actual override fun putString(key: String, value: String) {
        val target = file(key) ?: throw IOException("Offline storage is not open")
        val temp = File(target.parentFile, target.name + TMP)
        try {
            temp.writeText(value, Charsets.UTF_8)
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

    actual override fun remove(key: String) {
        file(key)?.delete()
    }

    private companion object Names {
        const val EXT = ".blob"
        const val TMP = ".tmp"
    }
}
