package io.tripventory.compose.settings

import com.russhwolf.settings.Settings
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Non-secret, account-independent guard against reopening incompletely erased local data. */
internal class AccountCleanupGuard(private val settings: Settings) {
    private val key = "tripventory.account.local-cleanup-required"

    fun blocked(): Boolean = runCatching { settings.getBoolean(key, false) }.getOrDefault(true)

    /** Returns the safe in-process state even when a local write fails. */
    fun setBlocked(required: Boolean): Boolean {
        val saved = runCatching { settings.putBoolean(key, required) }.isSuccess
        return required || !saved
    }
}

/** Remote erasure has succeeded. Mark the blocker first, attempt each local cleanup
 * (including auth termination) and clear the blocker only after all steps succeed. */
internal suspend fun runPostErasureCleanup(
    setBlocked: (Boolean) -> Unit,
    vararg steps: suspend () -> Unit,
) = withContext(NonCancellable) {
    setBlocked(true)
    var firstFailure: Throwable? = null
    for (step in steps) {
        runCatching { step() }.onFailure { if (firstFailure == null) firstFailure = it }
    }
    firstFailure?.let { throw it }
    setBlocked(false)
}
