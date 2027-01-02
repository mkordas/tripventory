package io.tripventory.compose.flight.share

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Coroutine-safe wrapper for Fly Together API calls.
 * ALWAYS rethrows [CancellationException] so cancelled scopes never mutate UI state or fake errors.
 */
internal suspend fun <T> runShareCall(block: suspend () -> T): Result<T> = try {
    val value = block()
    currentCoroutineContext().ensureActive()
    Result.success(value)
} catch (c: CancellationException) {
    throw c
} catch (t: Throwable) {
    currentCoroutineContext().ensureActive()
    Result.failure(t)
}
