package io.tripventory.compose.motion.artifacts

import io.tripventory.shared.domain.motion.MotionJobRevision
import io.tripventory.shared.domain.motion.MotionJobScope

internal enum class MotionArtifactPart { VIDEO, POSTER }

internal enum class MotionArtifactFailure {
    ACCESS_DENIED, ACTIVE_JOB, STALE_RENDER, JOB_EXPIRED, QUOTA_EXCEEDED, INVALID_OUTPUT,
    EXPIRED, MISSING, UNSUPPORTED, STORAGE_UNAVAILABLE,
}

internal class MotionArtifactException(val failure: MotionArtifactFailure) : Exception(failure.name)

internal fun artifactFailure(failure: MotionArtifactFailure): Nothing = throw MotionArtifactException(failure)

internal data class MotionArtifact(
    val id: String,
    val scope: MotionJobScope,
    val revision: MotionJobRevision,
    val expiresAtMs: Long,
    val videoBytes: Long,
    val posterBytes: Long,
)

/** One exclusive, app-private device store. Only the lifecycle may grant readers access. */
internal interface MotionArtifactStore {
    /** Release the exclusive device-store lease; committed artifacts retain their normal expiry. */
    fun close() {}
    /** Remove interrupted writes and any unpublished or retired files from earlier runs. */
    fun recover()
    fun list(): List<MotionArtifact>
    fun find(id: String): MotionArtifact?
    fun stage(): String
    fun append(id: String, part: MotionArtifactPart, chunk: ByteArray)

    /** Publish both parts and their metadata atomically. Failure must leave nothing readable. */
    fun publish(artifact: MotionArtifact)
    fun discard(id: String)
    fun delete(id: String)
    fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray
}

internal object UnsupportedMotionArtifactStore : MotionArtifactStore {
    override fun recover(): Unit = unsupported()
    override fun list(): List<MotionArtifact> = unsupported()
    override fun find(id: String): MotionArtifact? = unsupported()
    override fun stage(): String = unsupported()
    override fun append(id: String, part: MotionArtifactPart, chunk: ByteArray): Unit = unsupported()
    override fun publish(artifact: MotionArtifact): Unit = unsupported()
    override fun discard(id: String): Unit = unsupported()
    override fun delete(id: String): Unit = unsupported()
    override fun read(id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray = unsupported()

    private fun unsupported(): Nothing = artifactFailure(MotionArtifactFailure.UNSUPPORTED)
}
