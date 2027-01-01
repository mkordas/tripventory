package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Observe the exact storage generation within the foreground budget without joining a platform
 * callback that may ignore cancellation. Identity, privacy authority and publication remain
 * owned by the caller; this helper owns only the session-scoped observation lifecycle.
 */
internal suspend fun awaitDateOnlyGenerationReceipt(
    receipt: (suspend () -> GenerationReceiptOutcome)?,
    launchLateReceipt: ((suspend () -> Unit) -> Job)?,
    receiptFence: Mutex?,
    current: () -> Boolean,
    finish: suspend (GenerationReceiptOutcome?) -> Boolean,
    retirePending: () -> Unit,
    publishPending: () -> Unit,
): Boolean {
    if (receipt == null) return finish(GenerationReceiptOutcome.Failed)
    // Direct callers without a session-owned observer retain the existing
    // foreground-only contract. The ordinary controller always supplies one.
    if (launchLateReceipt == null) {
        val immediate = withTimeoutOrNull(2_000L) { receipt() }
        currentCoroutineContext().ensureActive()
        return finish(immediate)
    }
    // Keep the exact primary observation outside the foreground coroutine.
    // withTimeout around a platform await still joins cancellation of that
    // await; a noncooperative callback can therefore hold the history mutex.
    // Waiting on an independent Deferred releases the foreground at the
    // existing two-second budget without granting an offline receipt.
    val result = CompletableDeferred<Boolean>()
    val observer = launchLateReceipt {
        if (current()) kotlinx.coroutines.coroutineScope {
            // Pending is published after two seconds in the foreground;
            // another two seconds retire its spinner, not the exact receipt.
            val timer = launch { kotlinx.coroutines.delay(4_000L); retirePending() }
            try {
                val outcome = try {
                    if (receiptFence == null) receipt()
                    else receiptFence.withLock { if (current()) receipt() else null }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    // A platform observation failure is not an authoritative
                    // storage acknowledgement and must not escape this session job.
                    GenerationReceiptOutcome.Failed
                }
                result.complete(finish(outcome))
            } finally {
                timer.cancel()
            }
        }
    }
    // Also runs when the owner cancels before the coroutine body ever starts.
    observer.invokeOnCompletion {
        result.complete(false)
        retirePending()
    }
    val immediate = try {
        val settled = withTimeoutOrNull(2_000L) { result.await() }
        currentCoroutineContext().ensureActive()
        settled
    } catch (cancelled: CancellationException) {
        observer.cancel()
        throw cancelled
    }
    if (!current()) {
        observer.cancel()
        return false
    }
    if (immediate != null) return immediate
    // The observer can finish just as the foreground timeout is delivered.
    // Never overwrite an already published result with a late Pending.
    if (!result.isCompleted) publishPending()
    return false
}
