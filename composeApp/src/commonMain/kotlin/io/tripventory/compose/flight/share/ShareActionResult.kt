package io.tripventory.compose.flight.share

import kotlinx.coroutines.CancellationException

/**
 * Coroutine-safe wrapper for Fly Together API calls.
 * ALWAYS rethrows [CancellationException] so cancelled scopes never mutate UI state or fake errors.
 */
internal suspend fun <T> runShareCall(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (c: CancellationException) {
    throw c
} catch (t: Throwable) {
    Result.failure(t)
}
