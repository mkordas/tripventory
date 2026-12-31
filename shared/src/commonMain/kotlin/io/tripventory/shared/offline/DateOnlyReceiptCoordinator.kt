package io.tripventory.shared.offline

import io.tripventory.shared.offline.store.GenerationReceiptOutcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Coordinates foreground history availability and the separately owner-owned primary receipt. */
internal suspend fun coordinateDateOnlyReceipt(
    receipt: suspend () -> GenerationReceiptOutcome,
    launchLateReceipt: ((suspend () -> Unit) -> Job)?,
    current: () -> Boolean,
    finish: suspend (GenerationReceiptOutcome?) -> Boolean,
    publish: (DateOnlyReceiptStatus) -> Unit,
    retirePending: () -> Unit,
): Boolean {
    // The foreground bound remains exactly two seconds. If the caller
    // owns background observation, do not put platform receipt waiting
    // inside that deadline's coroutine: a storage callback that cannot
    // cooperate with cancellation can otherwise keep the entire history
    // load suspended after both authoritative API sources have returned.
    if (launchLateReceipt == null) {
        val immediate = withTimeoutOrNull(2_000L) { receipt() }
        currentCoroutineContext().ensureActive()
        return finish(immediate)
    }
    val completed = CompletableDeferred<Boolean>()
    val pending = CompletableDeferred<Unit>()
    val observer = launchLateReceipt {
        if (current()) kotlinx.coroutines.coroutineScope {
            val timer = launch {
                pending.await()
                kotlinx.coroutines.delay(2_000L)
                retirePending()
            }
            // This child can finish cancellation independently of a
            // non-cooperative platform receipt. Retire our exact Pending
            // state as soon as the owner cancels; the receipt's Job itself
            // might not complete until much later.
            timer.invokeOnCompletion { retirePending() }
            try { completed.complete(finish(receipt())) } finally { timer.cancel() }
        }
    }
    // Also covers cancellation before the owner job starts. It must not
    // overwrite a newer generation or claim a durable result.
    observer.invokeOnCompletion {
        completed.complete(false)
        retirePending()
    }
    val immediate = try {
        withTimeoutOrNull(2_000L) { completed.await() }
    } catch (cancelled: CancellationException) {
        observer.cancel()
        throw cancelled
    }
    if (!current()) {
        observer.cancel()
        return false
    }
    if (immediate != null) return immediate
    // Cancellation of this small foreground wait does not cancel the
    // owner-owned storage observation, which can still confirm exactly
    // this manifest later. A result already published wins the race.
    if (!completed.isCompleted) {
        if (observer.isActive) {
            publish(DateOnlyReceiptStatus.Pending)
            pending.complete(Unit)
            // Cancellation racing publication cannot leave Pending behind
            // if the timer child already completed.
            if (!observer.isActive) retirePending()
        } else publish(DateOnlyReceiptStatus.Unconfirmed)
    }
    return false
}
