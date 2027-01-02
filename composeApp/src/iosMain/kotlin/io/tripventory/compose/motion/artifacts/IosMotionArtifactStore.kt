package io.tripventory.compose.motion.artifacts

import io.tripventory.shared.domain.motion.MotionJobRevision
import io.tripventory.shared.domain.motion.MotionJobScope
import kotlinx.cinterop.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import platform.Foundation.*
import platform.posix.*

/** App-private, no-backup, same-volume store. All access goes through the shared lifecycle. */
@OptIn(ExperimentalForeignApi::class)
internal class IosMotionArtifactStore(private val root: String) : MotionArtifactStore {
    private val stageRoot = "$root/staging"
    private val published = "$root/published"
    private val retired = "$root/retired"
    private val lease = open("$root/lease", O_CREAT or O_RDWR or O_NOFOLLOW, 384).also {
        check(it >= 0)
        if (flock(it, LOCK_EX or LOCK_NB) != 0) {
            platform.posix.close(it)
            artifactFailure(MotionArtifactFailure.ACTIVE_JOB)
        }
    }

    override fun close() { platform.posix.close(lease) }

    override fun recover(): Unit = storage {
        listOf(stageRoot, published, retired).forEach(::ensureDirectory)
        entries(stageRoot).forEach { removeDirectory("$stageRoot/$it") }
        entries(retired).forEach { removeDirectory("$retired/$it") }
    }

    override fun list(): List<MotionArtifact> = storage {
        entries(published).mapNotNull { id ->
            if (!valid(id)) return@mapNotNull null
            find(id) ?: run { delete(id); null }
        }
    }

    override fun find(id: String): MotionArtifact? {
        if (!valid(id)) return null
        return try {
            val dir = "$published/$id"
            val size = fileSize("$dir/meta")
            if (size !in 1..16384L) return null
            val meta = Json.decodeFromString<Metadata>(readFile("$dir/meta", 0L, size.toInt()).decodeToString())
            val artifact = meta.artifact(id)
            artifact.takeIf { matches(dir, it) }
        } catch (_: Exception) { null }
    }

    override fun stage(): String = storage { newDirectory(stageRoot).substringAfterLast('/') }

    override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray): Unit = storage {
        require(valid(id))
        appendFile("$stageRoot/$id/${part.fileName}", chunk)
    }

    override fun publish(artifact: MotionArtifact): Unit = storage {
        val id = artifact.id
        require(valid(id))
        val dir = "$stageRoot/$id"
        if (!matches(dir, artifact)) artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
        createFile("$dir/meta")
        appendFile("$dir/meta", Json.encodeToString(Metadata.serializer(), Metadata.from(artifact)).encodeToByteArray())
        check(rename(dir, "$published/$id") == 0)
    }

    override fun discard(id: String): Unit = storage {
        require(valid(id))
        removeDirectory("$stageRoot/$id")
    }

    override fun delete(id: String): Unit = storage {
        require(valid(id))
        val original = "$published/$id"
        val hidden = "$retired/$id"
        if (manager.fileExistsAtPath(original)) {
            check(rename(original, hidden) == 0)
        }
        removeDirectory(hidden)
    }

    override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray = storage {
        require(valid(id))
        readFile("$published/$id/${part.fileName}", offset, length)
    }

    private inline fun <T> storage(action: () -> T): T = try {
        action()
    } catch (failure: MotionArtifactException) {
        throw failure
    } catch (_: Exception) {
        artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
    }

    private fun matches(dir: String, artifact: MotionArtifact): Boolean =
        artifact.videoBytes > 0 && artifact.posterBytes > 0 &&
            fileSize("$dir/video.mp4") == artifact.videoBytes &&
            fileSize("$dir/poster.png") == artifact.posterBytes

    @Serializable
    private data class Metadata(
        val account: String, val device: String, val revision: Int, val hash: String,
        val expires: Long, val video: Long, val poster: Long,
    ) {
        fun artifact(id: String) = MotionArtifact(id, MotionJobScope(account, device),
            MotionJobRevision(revision, hash), expires, video, poster)
        companion object {
            fun from(a: MotionArtifact) = Metadata(a.scope.accountId, a.scope.deviceId, a.revision.number,
                a.revision.scriptHash, a.expiresAtMs, a.videoBytes, a.posterBytes)
        }
    }

    companion object {
        private val manager get() = NSFileManager.defaultManager
        private val idPattern = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        private fun valid(id: String) = idPattern.matches(id)
        private val MotionArtifactPart.fileName get() = if (this == MotionArtifactPart.VIDEO) "video.mp4" else "poster.png"

        private fun ensureDirectory(path: String) {
            if (mkdir(path, 448u) != 0) {
                val attr = manager.attributesOfItemAtPath(path, error = null)
                check(attr?.get(NSFileType) == NSFileTypeDirectory)
            }
        }

        private fun newDirectory(parent: String): String {
            val path = "$parent/${NSUUID().UUIDString.lowercase()}"
            check(mkdir(path, 448u) == 0)
            return path
        }

        fun scratchDirectory(root: String, kind: String): String {
            require(kind == "render" || kind == "delivery")
            val parent = "$root/$kind"
            ensureDirectory(parent)
            return newDirectory(parent)
        }

        private fun entries(path: String): List<String> =
            checkNotNull(manager.contentsOfDirectoryAtPath(path, error = null)).filterIsInstance<String>()

        fun removeDirectory(path: String) {
            if (manager.fileExistsAtPath(path)) check(manager.removeItemAtPath(path, error = null))
        }

        fun createFile(path: String) {
            val fd = open(path, O_CREAT or O_EXCL or O_WRONLY or O_NOFOLLOW, 384)
            check(fd >= 0)
            platform.posix.close(fd)
        }

        fun appendFile(path: String, bytes: ByteArray) {
            require(bytes.isNotEmpty())
            val fd = open(path, O_CREAT or O_WRONLY or O_APPEND or O_NOFOLLOW, 384)
            check(fd >= 0)
            try {
                bytes.usePinned { pinned ->
                    var offset = 0
                    while (offset < bytes.size) {
                        val n = write(fd, pinned.addressOf(offset), (bytes.size - offset).toULong()).toInt()
                        check(n > 0)
                        offset += n
                    }
                }
            } finally { platform.posix.close(fd) }
        }

        fun fileSize(path: String): Long {
            val attr = manager.attributesOfItemAtPath(path, error = null) ?: return -1
            if (attr[NSFileType] != NSFileTypeRegular) return -1
            return (attr[NSFileSize] as? NSNumber)?.longLongValue ?: -1
        }

        fun readFile(path: String, offset: Long, length: Int): ByteArray {
            require(offset >= 0L && length in 1..1024 * 1024)
            val fd = open(path, O_RDONLY or O_NOFOLLOW)
            check(fd >= 0)
            try {
                check(lseek(fd, offset, SEEK_SET) == offset)
                return ByteArray(length).also { bytes ->
                    bytes.usePinned { pinned ->
                        var nRead = 0
                        while (nRead < length) {
                            val n = platform.posix.read(fd, pinned.addressOf(nRead), (length - nRead).toULong()).toInt()
                            check(n > 0)
                            nRead += n
                        }
                    }
                }
            } finally { platform.posix.close(fd) }
        }
    }
}
