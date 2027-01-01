package io.tripventory.compose.explore.map

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal actual val platformOfflineChoiceFence: OfflineChoiceFence = object : OfflineChoiceFence {
    private fun target(): File {
        val base = System.getProperty("tripventory.offline.dir")?.let(::File)
            ?: File(System.getProperty("user.home"), ".tripventory")
        check(base.isDirectory || base.mkdirs())
        return File(base, "map-choice-fence")
    }
    override fun read(): String? = target().takeIf { it.isFile }?.readText()
    override fun write(token: String): Boolean {
        val file = target()
        val tmp = Files.createTempFile(file.parentFile.toPath(), "map-choice-", ".tmp")
        try {
            FileOutputStream(tmp.toFile()).use { it.write(token.toByteArray()); it.fd.sync() }
            Files.move(tmp, file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
            return true
        } finally { Files.deleteIfExists(tmp) }
    }
}
