package io.tripventory.shared.domain.motion

import io.tripventory.shared.domain.motion.MotionJobCommand as C
import io.tripventory.shared.domain.motion.MotionJobStatus as S
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MotionJobStateMachineTest {
    private val scope = MotionJobScope("acct", "dev")
    private val fresh = MotionJobState(scope)
    private val ttl = 1000L

    private fun run(s: MotionJobState, c: C, now: Long = 0) = MotionJobStateMachine.reduce(s, c, now)
    private fun MotionJobResult.rejected() = (outcome as MotionJobOutcome.Rejected).reason
    private fun MotionJobState.requested(id: String = "j1", hash: String = "h1") = run(this, C.Request(id, hash, ttl)).state
    private fun MotionJobState.running(id: String = "j1") = run(this, C.Start(id)).state

    @Test
    fun happyPathQueuedRunningCompleted() {
        val s = fresh.requested().running()
        assertEquals(S.RUNNING, s.job?.status)
        val done = run(s, C.Complete("j1", 1), 10)
        assertEquals(MotionJobOutcome.Applied, done.outcome)
        assertEquals(S.COMPLETED, done.state.job?.status)
        assertNull(done.state.activeJob)
    }

    @Test
    fun illegalTransitions() {
        val queued = fresh.requested()
        assertEquals(MotionJobRejection.ILLEGAL_TRANSITION, run(queued, C.Complete("j1", 1)).rejected())
        assertEquals(MotionJobRejection.UNKNOWN_JOB, run(queued, C.Start("nope")).rejected())
        assertEquals(MotionJobRejection.UNKNOWN_JOB, run(fresh, C.Cancel("j1")).rejected())
        assertEquals(MotionJobRejection.INVALID_REQUEST, run(queued, C.Fail("j1", " ", true)).rejected())
        val done = queued.running().let { run(it, C.Complete("j1", 1)).state }
        assertEquals(MotionJobRejection.ALREADY_TERMINAL, run(done, C.Start("j1")).rejected())
        assertEquals(MotionJobRejection.ALREADY_TERMINAL, run(done, C.Fail("j1", "x", true)).rejected())
    }

    @Test
    fun terminalStatesAreMonotonic() {
        val s = fresh.requested().running()
        val canceled = run(s, C.Cancel("j1")).state
        listOf(C.Start("j1"), C.Complete("j1", 1), C.Fail("j1", "x", true), C.Expire("j1")).forEach {
            val r = run(canceled, it, 5)
            assertEquals(S.CANCELED, r.state.job?.status)
            assertTrue(r.outcome !is MotionJobOutcome.Applied)
        }
    }

    @Test
    fun cancelCompleteRaceFirstWins() {
        val s = fresh.requested().running()
        val a = run(run(s, C.Cancel("j1")).state, C.Complete("j1", 1))
        assertEquals(MotionJobRejection.ALREADY_TERMINAL, a.rejected())
        assertEquals(S.CANCELED, a.state.job?.status)
        val b = run(run(s, C.Complete("j1", 1)).state, C.Cancel("j1"))
        assertEquals(MotionJobRejection.ALREADY_TERMINAL, b.rejected())
        assertEquals(S.COMPLETED, b.state.job?.status)
    }

    @Test
    fun duplicateRequestsAreIdempotentAndSecondActiveJobRejected() {
        val s = fresh.requested()
        val dup = run(s, C.Request("j1", "h1", ttl))
        assertEquals(MotionJobOutcome.Duplicate, dup.outcome)
        assertEquals(s, dup.state)
        assertEquals(MotionJobRejection.ACTIVE_JOB_EXISTS, run(s, C.Request("j2", "h2", ttl)).rejected())
        assertEquals(MotionJobOutcome.Duplicate, run(s.running(), C.Start("j1")).outcome)
        val canceled = run(s, C.Cancel("j1")).state
        assertEquals(MotionJobOutcome.Duplicate, run(canceled, C.Cancel("j1")).outcome)
        assertEquals(MotionJobOutcome.Duplicate, run(canceled, C.Request("j1", "h1", ttl)).outcome)
    }

    @Test
    fun invalidRequestsRejected() {
        listOf(C.Request("", "h", ttl), C.Request("j", "", ttl), C.Request("j", "h", 0), C.Request("j", "h", Long.MAX_VALUE))
            .forEach { assertEquals(MotionJobRejection.INVALID_REQUEST, run(fresh, it).rejected()) }
    }

    @Test
    fun expiryAppliesBeforeAnyCommandAndWinsOverLateCompletion() {
        val s = fresh.requested().running()
        val late = run(s, C.Complete("j1", 1), now = ttl)
        assertEquals(MotionJobRejection.JOB_EXPIRED, late.rejected())
        assertEquals(S.EXPIRED, late.state.job?.status)
        assertEquals(MotionJobOutcome.Duplicate, run(late.state, C.Expire("j1"), ttl + 1).outcome)
        assertEquals(MotionJobOutcome.Applied, run(s, C.Expire("j1"), ttl).outcome)
        // Just before the deadline the job is still alive.
        assertEquals(MotionJobOutcome.Applied, run(s, C.Complete("j1", 1), ttl - 1).outcome)
        // An expired job frees the lane.
        assertEquals(MotionJobOutcome.Applied, run(s, C.Request("j2", "h2", ttl), ttl).outcome)
    }

    @Test
    fun retryOnlyAfterRetryableFailureSameRevisionBoundedAttempts() {
        var s = fresh.requested().running()
        s = run(s, C.Fail("j1", "oom", retryable = true)).state
        val r = run(s, C.Retry("j2", "j1", ttl), 5)
        assertEquals(MotionJobOutcome.Applied, r.outcome)
        assertEquals(2, r.state.job?.attempt)
        assertEquals(s.job?.revision, r.state.job?.revision)
        assertEquals(MotionJobOutcome.Duplicate, run(r.state, C.Retry("j2", "j1", ttl)).outcome)
        // third attempt allowed, fourth refused
        var cur = run(run(r.state, C.Start("j2")).state, C.Fail("j2", "oom", true)).state
        cur = run(cur, C.Retry("j3", "j2", ttl)).state
        cur = run(run(cur, C.Start("j3")).state, C.Fail("j3", "oom", true)).state
        assertEquals(MotionJobRejection.RETRY_LIMIT, run(cur, C.Retry("j4", "j3", ttl)).rejected())
    }

    @Test
    fun retryRejectedWhenNotRetryableOrNotFailedOrWrongJob() {
        val failedHard = run(fresh.requested(), C.Fail("j1", "bad", retryable = false)).state
        assertEquals(MotionJobRejection.NOT_RETRYABLE, run(failedHard, C.Retry("j2", "j1", ttl)).rejected())
        val canceled = run(fresh.requested(), C.Cancel("j1")).state
        assertEquals(MotionJobRejection.NOT_RETRYABLE, run(canceled, C.Retry("j2", "j1", ttl)).rejected())
        assertEquals(MotionJobRejection.UNKNOWN_JOB, run(failedHard, C.Retry("j2", "zzz", ttl)).rejected())
        assertEquals(MotionJobRejection.ACTIVE_JOB_EXISTS, run(fresh.requested(), C.Retry("j2", "j1", ttl)).rejected())
    }

    @Test
    fun revisionNumbersNeverReusedAndStaleCompletionRejected() {
        val first = run(fresh.requested(), C.Cancel("j1")).state
        val second = run(first, C.Request("j2", "h1", ttl)).state // same hash, still a new revision
        assertEquals(2, second.job?.revision?.number)
        assertEquals(MotionJobRejection.STALE_REVISION, run(second.running("j2"), C.Complete("j2", 1)).rejected())
        assertEquals(MotionJobOutcome.Applied, run(second.running("j2"), C.Complete("j2", 2)).outcome)
    }

    @Test
    fun retryOfOlderRevisionIsStale() {
        val failed = run(fresh.requested(), C.Fail("j1", "oom", true)).state
        val stale = failed.copy(lastRevisionNumber = 2) // a newer revision was issued elsewhere
        assertEquals(MotionJobRejection.STALE_REVISION, run(stale, C.Retry("j2", "j1", ttl)).rejected())
    }
}
