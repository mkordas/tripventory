package io.tripventory.compose.motion.artifacts

import io.tripventory.shared.domain.motion.MotionJobRevision
import io.tripventory.shared.domain.motion.MotionJobScope
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.UTFDataFormatException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.APPEND
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.util.UUID

/** [open] requires a dedicated, app-private directory for the current device. */
internal class JvmMotionArtifactStore private constructor(
    root: Path,
    private val leaseFile: FileChannel,
    private val lease: FileLock,
) : MotionArtifactStore, AutoCloseable {
    private val staging = root.resolve("staging")
    private val published = root.resolve("published")
    private val retired = root.resolve("retired")

    override fun recover() = io {
        Files.createDirectories(staging)
        Files.createDirectories(published)
        Files.createDirectories(retired)
        entries(staging).forEach(::removeTree)
        entries(retired).forEach(::removeTree)
    }

    override fun list(): List<MotionArtifact> = io {
        entries(published).mapNotNull { dir ->
            val id = dir.fileName.toString()
            if (!validId(id)) return@mapNotNull null
            load(dir, id) ?: run {
                delete(id)
                null
            }
        }
    }

    override fun find(id: String): MotionArtifact? = io {
        if (validId(id)) load(published.resolve(id), id) else null
    }

    override fun stage(): String = io {
        val id = UUID.randomUUID().toString()
        Files.createDirectory(staging.resolve(id))
        id
    }

    override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray) = io {
        Files.newOutputStream(staging.resolve(id).resolve(fileName(part)), CREATE, APPEND, NOFOLLOW_LINKS).use {
            it.write(chunk)
        }
    }

    override fun publish(artifact: MotionArtifact) = io {
        val dir = staging.resolve(artifact.id)
        if (!matches(dir, artifact)) artifactFailure(MotionArtifactFailure.INVALID_OUTPUT)
        DataOutputStream(Files.newOutputStream(dir.resolve(MANIFEST), CREATE_NEW, WRITE)).use { output ->
            output.writeUTF(artifact.scope.accountId)
            output.writeUTF(artifact.scope.deviceId)
            output.writeInt(artifact.revision.number)
            output.writeUTF(artifact.revision.scriptHash)
            output.writeLong(artifact.expiresAtMs)
            output.writeLong(artifact.videoBytes)
            output.writeLong(artifact.posterBytes)
        }
        Files.move(dir, published.resolve(artifact.id), ATOMIC_MOVE)
        Unit
    }

    override fun discard(id: String) = io { removeTree(staging.resolve(id)) }

    override fun delete(id: String) = io {
        val dir = published.resolve(id)
        val hidden = retired.resolve(id)
        if (Files.exists(dir, NOFOLLOW_LINKS)) {
            try {
                Files.move(dir, hidden, ATOMIC_MOVE)
            } catch (_: NoSuchFileException) {
                // Storage may evict the directory before deletion.
            }
        }
        removeTree(hidden)
    }

    override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray = io {
        val bytes = ByteArray(length)
        val buffer = ByteBuffer.wrap(bytes)
        try {
            Files.newByteChannel(published.resolve(id).resolve(fileName(part)), NOFOLLOW_LINKS).use { channel ->
                channel.position(offset)
                while (buffer.hasRemaining()) {
                    if (channel.read(buffer) < 0) artifactFailure(MotionArtifactFailure.MISSING)
                }
            }
        } catch (_: NoSuchFileException) {
            artifactFailure(MotionArtifactFailure.MISSING)
        }
        bytes
    }

    override fun close() {
        leaseFile.close()
    }

    private fun load(dir: Path, id: String): MotionArtifact? {
        if (!Files.isDirectory(dir, NOFOLLOW_LINKS)) return null
        return try {
            DataInputStream(Files.newInputStream(dir.resolve(MANIFEST), NOFOLLOW_LINKS)).use { input ->
                val scope = MotionJobScope(input.readUTF(), input.readUTF())
                val revision = MotionJobRevision(input.readInt(), input.readUTF())
                val artifact = MotionArtifact(id, scope, revision, input.readLong(), input.readLong(), input.readLong())
                artifact.takeIf { input.read() == -1 && matches(dir, artifact) }
            }
        } catch (_: NoSuchFileException) {
            null
        } catch (_: EOFException) {
            null
        } catch (_: UTFDataFormatException) {
            null
        }
    }

    private fun matches(dir: Path, artifact: MotionArtifact): Boolean =
        matches(dir.resolve(fileName(MotionArtifactPart.VIDEO)), artifact.videoBytes) &&
            matches(dir.resolve(fileName(MotionArtifactPart.POSTER)), artifact.posterBytes)

    private fun matches(path: Path, size: Long): Boolean =
        size > 0 && Files.isRegularFile(path, NOFOLLOW_LINKS) && Files.size(path) == size

    private inline fun <T> io(action: () -> T): T {
        if (!lease.isValid) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
        return storageIo(action)
    }

    companion object {
        private const val MANIFEST = "artifact.v1"
        private val idPattern = Regex("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")
        private val ownerOnly = PosixFilePermissions.fromString("rwx------")

        fun open(root: Path): JvmMotionArtifactStore = storageIo {
            val directory = root.toAbsolutePath().normalize()
            preparePrivateDirectory(directory)
            val channel = FileChannel.open(directory.resolve(".lease"), CREATE, WRITE, NOFOLLOW_LINKS)
            try {
                val lock = channel.tryLock() ?: artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
                JvmMotionArtifactStore(directory, channel, lock)
            } catch (e: Exception) {
                channel.close()
                if (e is OverlappingFileLockException) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
                throw e
            }
        }

        private fun preparePrivateDirectory(directory: Path) {
            if ("posix" in directory.fileSystem.supportedFileAttributeViews()) {
                Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(ownerOnly))
                val permissions = Files.getPosixFilePermissions(directory, NOFOLLOW_LINKS)
                if (!ownerOnly.containsAll(permissions)) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
            }
            // On other filesystems the platform host supplies a pre-existing, access-controlled directory.
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) artifactFailure(MotionArtifactFailure.UNSUPPORTED)
        }

        private fun validId(id: String) = idPattern.matches(id)

        private fun fileName(part: MotionArtifactPart) = when (part) {
            MotionArtifactPart.VIDEO -> "video.mp4"
            MotionArtifactPart.POSTER -> "poster.png"
        }

        private fun entries(dir: Path): List<Path> = Files.newDirectoryStream(dir).use { it.toList() }

        private fun removeTree(path: Path) {
            if (Files.isDirectory(path, NOFOLLOW_LINKS)) entries(path).forEach(::removeTree)
            Files.deleteIfExists(path)
        }

        private inline fun <T> storageIo(action: () -> T): T = try {
            action()
        } catch (_: AtomicMoveNotSupportedException) {
            artifactFailure(MotionArtifactFailure.UNSUPPORTED)
        } catch (_: UnsupportedOperationException) {
            artifactFailure(MotionArtifactFailure.UNSUPPORTED)
        } catch (_: IOException) {
            artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
        } catch (_: SecurityException) {
            artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
        }
    }
}
