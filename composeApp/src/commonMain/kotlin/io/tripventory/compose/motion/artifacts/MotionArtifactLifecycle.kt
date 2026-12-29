package io.tripventory.compose.motion.artifacts

import io.tripventory.shared.domain.motion.MotionJobCommand
import io.tripventory.shared.domain.motion.MotionJobOutcome
import io.tripventory.shared.domain.motion.MotionJobRevision
import io.tripventory.shared.domain.motion.MotionJobScope
import io.tripventory.shared.domain.motion.MotionJobState
import io.tripventory.shared.domain.motion.MotionJobStateMachine
import io.tripventory.shared.domain.motion.MotionJobStatus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Clock

internal enum class MotionArtifactContact { VERIFIED, OFFLINE, REVOKED }

/**
 * Serializes job transitions and storage changes on one device. The host supplies authenticated
 * account events and calls disk-backed implementations from its I/O dispatcher.
 */
internal class MotionArtifactLifecycle(
    private val deviceId: String,
    private val store: MotionArtifactStore,
    private val maxBytes: Long,
    private val maxArtifacts: Int,
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    init {
        require(deviceId.isNotBlank() && maxBytes > 0 && maxArtifacts > 0)
    }

    class Session internal constructor(internal val scope: MotionJobScope)

    class Render internal constructor(
        internal val artifactId: String,
        val jobId: String,
        val revision: MotionJobRevision,
    )

    private class Pending(val render: Render, val remainingAtStart: Long) {
        var videoBytes = 0L
        var posterBytes = 0L
    }

    private val lock = Mutex()
    private var session: Session? = null
    private var jobState: MotionJobState? = null
    private var pending: Pending? = null
    private var closed = false
    private val accountsToPurge = mutableSetOf<MotionJobScope>()

    suspend fun activate(
        accountId: String,
        beforeForeignAccountPurge: (String) -> Unit = {},
        afterForeignAccountPurge: (String) -> Unit = {},
    ): Session = lock.withLock {
        if (closed) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
        require(accountId.isNotBlank())
        val scope = MotionJobScope(accountId, deviceId)
        session?.let { current ->
            if (current.scope == scope) return@withLock current
            revoke(current)
        }
        store.recover()
        val now = nowMs()
        val artifacts = store.list()
        // Record every discovered foreign owner before the first deletion. If any deletion fails,
        // the host's durable journal prevents a later cold restart as that owner from resurrecting files.
        val foreignAccounts = artifacts.map { it.scope.accountId }.filter { it != accountId }.distinct()
        foreignAccounts.forEach(beforeForeignAccountPurge)
        artifacts.forEach { artifact ->
            if (artifact.scope != scope || artifact.scope in accountsToPurge || now >= artifact.expiresAtMs) {
                store.delete(artifact.id)
            }
        }
        foreignAccounts.forEach(afterForeignAccountPurge)
        accountsToPurge.clear()
        val lastRevision = artifacts.filter { it.scope == scope }.maxOfOrNull { it.revision.number } ?: 0
        jobState = MotionJobState(scope, lastRevisionNumber = lastRevision)
        Session(scope).also { session = it }
    }

    suspend fun logout(current: Session) = lock.withLock {
        if (closed) return@withLock
        if (session === current || current.scope in accountsToPurge) purgeScope(current.scope)
    }

    /** Explicit erasure can run before any session has been activated on a cold start. */
    suspend fun purgeAccount(accountId: String) = lock.withLock {
        if (closed) artifactFailure(MotionArtifactFailure.STORAGE_UNAVAILABLE)
        require(accountId.isNotBlank())
        purgeScope(MotionJobScope(accountId, deviceId))
    }

    private fun purgeScope(scope: MotionJobScope) {
        accountsToPurge += scope
        session?.takeIf { it.scope == scope }?.let(::revoke)
        // Cold interrupted staging is not readable. Do not recover another
        // live account's stage if a caller is purging an old scope.
        if (pending == null) store.recover()
        store.list().filter { it.scope == scope }.forEach { store.delete(it.id) }
        accountsToPurge.remove(scope)
    }

    /** Close only the exclusive store lease, retaining committed unexpired owner artifacts. */
    suspend fun close() = lock.withLock {
        if (closed) return@withLock
        closed = true
        session = null
        jobState = null
        try {
            discardPending()
        } finally {
            store.close()
        }
    }

    /** The host calls this on authenticated contact. Connectivity loss alone does not revoke. */
    suspend fun onContact(current: Session, contact: MotionArtifactContact) {
        when (contact) {
            MotionArtifactContact.REVOKED -> logout(current)
            MotionArtifactContact.VERIFIED -> available(current)
            MotionArtifactContact.OFFLINE -> Unit
        }
    }

    suspend fun available(current: Session): List<MotionArtifact> = lock.withLock {
        checkSession(current)
        val now = nowMs()
        expireActiveJob(now)
        unexpiredArtifacts(now).filter { it.scope == current.scope }
    }

    suspend fun begin(current: Session, jobId: String, scriptHash: String, ttlMs: Long): Render = lock.withLock {
        checkSession(current)
        val now = nowMs()
        expireActiveJob(now)
        val queued = MotionJobStateMachine.reduce(
            checkNotNull(jobState), MotionJobCommand.Request(jobId, scriptHash, ttlMs), now,
        )
        if (pending != null) {
            val active = checkNotNull(queued.state.activeJob)
            if (queued.outcome == MotionJobOutcome.Duplicate && active.revision.scriptHash == scriptHash &&
                active.expiresAtMs - active.createdAtMs == ttlMs
            ) {
                return@withLock checkNotNull(pending).render
            }
            artifactFailure(MotionArtifactFailure.ACTIVE_JOB)
        }
        if (queued.outcome != MotionJobOutcome.Applied) artifactFailure(MotionArtifactFailure.STALE_RENDER)
        store.recover()
        val artifacts = unexpiredArtifacts(now)
        if (artifacts.size >= maxArtifacts) artifactFailure(MotionArtifactFailure.QUOTA_EXCEEDED)
        var remaining = maxBytes
        for (artifact in artifacts) {
            if (artifact.videoBytes > remaining) artifactFailure(MotionArtifactFailure.QUOTA_EXCEEDED)
            remaining -= artifact.videoBytes
            if (artifact.posterBytes > remaining) artifactFailure(MotionArtifactFailure.QUOTA_EXCEEDED)
            remaining -= artifact.posterBytes
        }
        if (remaining < MotionArtifactPart.entries.size) artifactFailure(MotionArtifactFailure.QUOTA_EXCEEDED)
        val running = MotionJobStateMachine.reduce(queued.state, MotionJobCommand.Start(jobId), now)
        val render = Render(store.stage(), jobId, checkNotNull(running.state.activeJob).revision)
        pending = Pending(render, remaining)
        jobState = running.state
        render
    }

    suspend fun append(current: Session, render: Render, part: MotionArtifactPart, chunk: ByteArray) = lock.withLock {
        val output = activeOutput(current, render, nowMs())
        require(chunk.size <= MAX_CHUNK_BYTES)
        if (chunk.isEmpty()) return@withLock
        val remaining = output.remainingAtStart - output.videoBytes - output.posterBytes
        if (chunk.size > remaining) {
            failOutput(output, MotionArtifactFailure.QUOTA_EXCEEDED)
        }
        try {
            store.append(render.artifactId, part, chunk)
        } catch (e: MotionArtifactException) {
            failOutput(output, e.failure)
        }
        when (part) {
            MotionArtifactPart.VIDEO -> output.videoBytes += chunk.size
            MotionArtifactPart.POSTER -> output.posterBytes += chunk.size
        }
    }

    /** The encoder/validator supplies the exact validated revision after both outputs are complete. */
    suspend fun publish(current: Session, render: Render, validatedRevision: MotionJobRevision): MotionArtifact =
        lock.withLock {
            val now = nowMs()
            val output = activeOutput(current, render, now)
            if (validatedRevision != render.revision || output.videoBytes == 0L || output.posterBytes == 0L) {
                failOutput(output, MotionArtifactFailure.INVALID_OUTPUT)
            }
            val completed = MotionJobStateMachine.reduce(
                checkNotNull(jobState), MotionJobCommand.Complete(render.jobId, validatedRevision.number), now,
            )
            check(completed.outcome == MotionJobOutcome.Applied)
            val artifact = MotionArtifact(
                render.artifactId, current.scope, render.revision, now + RETENTION_MS, output.videoBytes, output.posterBytes,
            )
            try {
                store.publish(artifact)
            } catch (e: MotionArtifactException) {
                failOutput(output, e.failure)
            }
            jobState = completed.state
            pending = null
            artifact
        }

    suspend fun cancel(current: Session, render: Render): Boolean = lock.withLock {
        checkSession(current)
        val now = nowMs()
        expireActiveJob(now)
        if (pending?.render !== render) return@withLock false
        applyTransition(MotionJobCommand.Cancel(render.jobId), now)
        discardPending()
        true
    }

    suspend fun read(current: Session, id: String, part: MotionArtifactPart, offset: Long, length: Int): ByteArray =
        lock.withLock {
            require(offset >= 0 && length in 1..MAX_CHUNK_BYTES)
            val artifact = ownedArtifact(current, id)
            if (nowMs() >= artifact.expiresAtMs) {
                store.delete(id)
                artifactFailure(MotionArtifactFailure.EXPIRED)
            }
            val size = when (part) {
                MotionArtifactPart.VIDEO -> artifact.videoBytes
                MotionArtifactPart.POSTER -> artifact.posterBytes
            }
            if (offset >= size) return@withLock ByteArray(0)
            store.read(id, part, offset, minOf(length.toLong(), size - offset).toInt())
        }

    /** Deletes the managed copy. Copies the user saved or shared elsewhere are outside app control. */
    suspend fun delete(current: Session, id: String) = lock.withLock {
        ownedArtifact(current, id)
        store.delete(id)
    }

    private fun checkSession(current: Session) {
        if (session !== current) artifactFailure(MotionArtifactFailure.ACCESS_DENIED)
    }

    private fun ownedArtifact(current: Session, id: String): MotionArtifact {
        checkSession(current)
        val artifact = store.find(id) ?: artifactFailure(MotionArtifactFailure.MISSING)
        if (artifact.scope != current.scope) artifactFailure(MotionArtifactFailure.MISSING)
        return artifact
    }

    private fun unexpiredArtifacts(now: Long): List<MotionArtifact> = store.list().filter { artifact ->
        val expired = now >= artifact.expiresAtMs
        if (expired) store.delete(artifact.id)
        !expired
    }

    private fun revoke(current: Session) {
        accountsToPurge += current.scope
        session = null
        jobState = null
        discardPending()
    }

    private fun activeOutput(current: Session, render: Render, now: Long): Pending {
        checkSession(current)
        expireActiveJob(now)
        val state = checkNotNull(jobState)
        if (state.job?.let { it.id == render.jobId && it.status == MotionJobStatus.EXPIRED } == true) {
            artifactFailure(MotionArtifactFailure.JOB_EXPIRED)
        }
        return pending?.takeIf { it.render === render } ?: artifactFailure(MotionArtifactFailure.STALE_RENDER)
    }

    private fun expireActiveJob(now: Long) {
        val active = jobState?.activeJob ?: return
        applyTransition(MotionJobCommand.Expire(active.id), now)
        if (jobState?.job?.status == MotionJobStatus.EXPIRED) discardPending()
    }

    private fun applyTransition(command: MotionJobCommand, now: Long) {
        jobState = MotionJobStateMachine.reduce(checkNotNull(jobState), command, now).state
    }

    private fun discardPending() {
        val output = pending ?: return
        pending = null
        store.discard(output.render.artifactId)
    }

    private fun failOutput(output: Pending, failure: MotionArtifactFailure): Nothing {
        applyTransition(MotionJobCommand.Fail(output.render.jobId, failure.name, retryable = true), nowMs())
        discardPending()
        artifactFailure(failure)
    }

    companion object {
        const val RETENTION_MS = 7L * 24 * 60 * 60 * 1000
        const val MAX_CHUNK_BYTES = 1024 * 1024
    }
}
