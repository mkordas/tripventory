package io.tripventory.roaming

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

/**
 * Optional shared-volume publication. Only operators may write here. The application
 * does not choose a filename from an HTTP request or grant itself any product rights.
 */
@Service
class MobilePublication(
    private val catalogue: MobileCatalogue,
    @Value("\${tripventory.mobile.file:}") private val file: String,
    @Value("\${tripventory.mobile.manage:false}") private val manage: Boolean,
) {
    private val path get() = Path.of(file).also { require(manage && it.isAbsolute) }

    @Synchronized
    fun update(action: String, csv: String = "", key: String = ""): String {
        val current = path
        val backup = current.resolveSibling(current.fileName.toString() + ".previous")
        val lock = current.resolveSibling(current.fileName.toString() + ".lock")
        java.nio.channels.FileChannel.open(lock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use {
                val previous = runCatching { read(current) }.getOrElse { failure ->
                    // Emergency stops must also work for corrupt or oversized manifests.
                    if (action != "stop") throw failure
                    replace(current, "")
                    catalogue.refresh()
                    return catalogue.status()
                }
                val candidate = when (action) {
                    "publish" -> csv.also { require(catalogue.preview(it).getValue("stagingBlocked") == 0) }
                    "rollback" -> {
                        require(Files.isRegularFile(backup))
                        read(backup).also { if (it.isNotEmpty()) require(catalogue.preview(it).getValue("stagingBlocked") == 0) }
                    }
                    "disable" -> catalogue.without(previous, key)
                    "stop" -> ""
                    else -> throw IllegalArgumentException("Unknown action")
                }
                if (candidate != previous) {
                    // An explicit stop is itself a version. Never replace a good backup with invalid input.
                    if (Files.isRegularFile(current) &&
                        (previous.isEmpty() || runCatching { catalogue.preview(previous).getValue("stagingBlocked") == 0 }.getOrDefault(false))) {
                        replace(backup, previous)
                    }
                    replace(current, candidate)
                }
                catalogue.refresh()
                return catalogue.status()
            }
        }
    }

    private fun read(path: Path): String {
        if (!Files.exists(path)) return ""
        val bytes = Files.newInputStream(path).use { it.readNBytes(1_000_001) }
        require(bytes.size <= 1_000_000)
        return bytes.decodeToString(throwOnInvalidSequence = true)
    }

    private fun replace(target: Path, text: String) {
        val bytes = text.toByteArray()
        require(bytes.size <= 1_000_000)
        val temp = Files.createTempFile(target.parent, ".mobile-", ".tmp")
        try {
            Files.write(temp, bytes)
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
