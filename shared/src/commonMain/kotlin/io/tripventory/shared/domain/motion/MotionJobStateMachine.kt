package io.tripventory.shared.domain.motion

/** Lifecycle of one local render job. Terminal states never transition again (monotonic). */
enum class MotionJobStatus(val terminal: Boolean) {
    QUEUED(false),
    RUNNING(false),
    COMPLETED(true),
    FAILED(true),
    CANCELED(true),
    EXPIRED(true),
}

/** The single-job lane: one active job per account/device. */
data class MotionJobScope(val accountId: String, val deviceId: String)

/** Identity of the script a job renders. [number] strictly increases per scope; never reused. */
data class MotionJobRevision(val number: Int, val scriptHash: String)

data class MotionJob(
    val id: String,
    val revision: MotionJobRevision,
    val status: MotionJobStatus,
    val attempt: Int,
    val createdAtMs: Long,
    val updatedAtMs: Long,
    val expiresAtMs: Long,
    val failureCode: String? = null,
    val retryable: Boolean = false,
)

/** Immutable state for one scope: the current-or-last job plus the revision counter. */
data class MotionJobState(
    val scope: MotionJobScope,
    val job: MotionJob? = null,
    val lastRevisionNumber: Int = 0,
) {
    val activeJob: MotionJob? get() = job?.takeIf { !it.status.terminal }
}

sealed interface MotionJobCommand {
    val jobId: String

    /** [jobId] doubles as the idempotency key. */
    data class Request(override val jobId: String, val scriptHash: String, val ttlMs: Long) : MotionJobCommand
    data class Start(override val jobId: String) : MotionJobCommand
    data class Complete(override val jobId: String, val revisionNumber: Int) : MotionJobCommand
    data class Fail(override val jobId: String, val code: String, val retryable: Boolean) : MotionJobCommand
    data class Cancel(override val jobId: String) : MotionJobCommand

    /** Starts a new job (new [jobId]) for the same revision after a retryable failure. */
    data class Retry(override val jobId: String, val previousJobId: String, val ttlMs: Long) : MotionJobCommand

    /** Applies expiry only; every other command also applies it first. */
    data class Expire(override val jobId: String) : MotionJobCommand
}

enum class MotionJobRejection {
    INVALID_REQUEST,
    ACTIVE_JOB_EXISTS,
    UNKNOWN_JOB,
    ILLEGAL_TRANSITION,
    ALREADY_TERMINAL,
    JOB_EXPIRED,
    STALE_REVISION,
    NOT_RETRYABLE,
    RETRY_LIMIT,
}

sealed interface MotionJobOutcome {
    data object Applied : MotionJobOutcome

    /** Same command repeated; state unchanged and safe to ignore. */
    data object Duplicate : MotionJobOutcome
    data class Rejected(val reason: MotionJobRejection) : MotionJobOutcome
}

/** [state] is always the authoritative state, including when expiry was applied before a rejection. */
data class MotionJobResult(val state: MotionJobState, val outcome: MotionJobOutcome)

object MotionJobStateMachine {
    const val MAX_ATTEMPTS = 3
    const val MAX_TTL_MS = 24L * 60 * 60 * 1000

    fun reduce(state: MotionJobState, command: MotionJobCommand, nowMs: Long): MotionJobResult {
        val s = expireIfDue(state, nowMs)
        return when (command) {
            is MotionJobCommand.Expire -> {
                val j = s.job
                if (j == null || j.id != command.jobId) reject(s, MotionJobRejection.UNKNOWN_JOB)
                else if (s !== state) applied(s) else if (j.status.terminal) dup(s) else applied(s)
            }
            is MotionJobCommand.Request -> request(s, command, nowMs)
            is MotionJobCommand.Retry -> retry(s, command, nowMs)
            is MotionJobCommand.Start -> mutate(s, command.jobId) { j ->
                when (j.status) {
                    MotionJobStatus.QUEUED -> applied(s.with(j.copy(status = MotionJobStatus.RUNNING, updatedAtMs = nowMs)))
                    MotionJobStatus.RUNNING -> dup(s)
                    else -> terminalReject(s, j)
                }
            }
            is MotionJobCommand.Complete -> mutate(s, command.jobId) { j ->
                when {
                    j.status.terminal -> terminalReject(s, j, MotionJobStatus.COMPLETED)
                    command.revisionNumber != j.revision.number -> reject(s, MotionJobRejection.STALE_REVISION)
                    j.status != MotionJobStatus.RUNNING -> reject(s, MotionJobRejection.ILLEGAL_TRANSITION)
                    else -> applied(s.with(j.copy(status = MotionJobStatus.COMPLETED, updatedAtMs = nowMs)))
                }
            }
            is MotionJobCommand.Fail -> mutate(s, command.jobId) { j ->
                when {
                    j.status.terminal -> terminalReject(s, j, MotionJobStatus.FAILED)
                    command.code.isBlank() -> reject(s, MotionJobRejection.INVALID_REQUEST)
                    else -> applied(
                        s.with(
                            j.copy(
                                status = MotionJobStatus.FAILED,
                                updatedAtMs = nowMs,
                                failureCode = command.code,
                                retryable = command.retryable,
                            ),
                        ),
                    )
                }
            }
            is MotionJobCommand.Cancel -> mutate(s, command.jobId) { j ->
                if (j.status.terminal) terminalReject(s, j, MotionJobStatus.CANCELED)
                else applied(s.with(j.copy(status = MotionJobStatus.CANCELED, updatedAtMs = nowMs)))
            }
        }
    }

    private fun request(s: MotionJobState, c: MotionJobCommand.Request, nowMs: Long): MotionJobResult {
        if (c.jobId.isBlank() || c.scriptHash.isBlank() || c.ttlMs !in 1..MAX_TTL_MS) {
            return reject(s, MotionJobRejection.INVALID_REQUEST)
        }
        val current = s.job
        if (current != null && current.id == c.jobId) return dup(s)
        if (s.activeJob != null) return reject(s, MotionJobRejection.ACTIVE_JOB_EXISTS)
        val revision = MotionJobRevision(s.lastRevisionNumber + 1, c.scriptHash)
        val job = MotionJob(c.jobId, revision, MotionJobStatus.QUEUED, 1, nowMs, nowMs, nowMs + c.ttlMs)
        return applied(s.copy(job = job, lastRevisionNumber = revision.number))
    }

    private fun retry(s: MotionJobState, c: MotionJobCommand.Retry, nowMs: Long): MotionJobResult {
        if (c.jobId.isBlank() || c.ttlMs !in 1..MAX_TTL_MS) return reject(s, MotionJobRejection.INVALID_REQUEST)
        val current = s.job
        if (current != null && current.id == c.jobId) return dup(s)
        if (s.activeJob != null) return reject(s, MotionJobRejection.ACTIVE_JOB_EXISTS)
        if (current == null || current.id != c.previousJobId) return reject(s, MotionJobRejection.UNKNOWN_JOB)
        if (current.status != MotionJobStatus.FAILED || !current.retryable) {
            return reject(s, MotionJobRejection.NOT_RETRYABLE)
        }
        if (current.revision.number != s.lastRevisionNumber) return reject(s, MotionJobRejection.STALE_REVISION)
        if (current.attempt >= MAX_ATTEMPTS) return reject(s, MotionJobRejection.RETRY_LIMIT)
        val job = MotionJob(
            c.jobId, current.revision, MotionJobStatus.QUEUED, current.attempt + 1, nowMs, nowMs, nowMs + c.ttlMs,
        )
        return applied(s.copy(job = job))
    }

    private fun expireIfDue(s: MotionJobState, nowMs: Long): MotionJobState {
        val j = s.activeJob ?: return s
        return if (nowMs >= j.expiresAtMs) s.with(j.copy(status = MotionJobStatus.EXPIRED, updatedAtMs = nowMs)) else s
    }

    private inline fun mutate(s: MotionJobState, jobId: String, block: (MotionJob) -> MotionJobResult): MotionJobResult {
        val j = s.job
        return if (j == null || j.id != jobId) reject(s, MotionJobRejection.UNKNOWN_JOB) else block(j)
    }

    /** Repeating the command that produced the terminal state is a duplicate; anything else lost the race. */
    private fun terminalReject(s: MotionJobState, j: MotionJob, repeated: MotionJobStatus? = null): MotionJobResult = when {
        repeated != null && j.status == repeated -> dup(s)
        j.status == MotionJobStatus.EXPIRED -> reject(s, MotionJobRejection.JOB_EXPIRED)
        else -> reject(s, MotionJobRejection.ALREADY_TERMINAL)
    }

    private fun MotionJobState.with(j: MotionJob) = copy(job = j)
    private fun applied(s: MotionJobState) = MotionJobResult(s, MotionJobOutcome.Applied)
    private fun dup(s: MotionJobState) = MotionJobResult(s, MotionJobOutcome.Duplicate)
    private fun reject(s: MotionJobState, r: MotionJobRejection) = MotionJobResult(s, MotionJobOutcome.Rejected(r))
}
