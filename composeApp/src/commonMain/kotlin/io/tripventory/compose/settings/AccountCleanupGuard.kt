package io.tripventory.compose.settings

import com.russhwolf.settings.Settings
import io.tripventory.compose.autovisit.AutoVisitRuntime
import io.tripventory.compose.explore.map.OfflineRegionsRuntime
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Non-secret guard against reopening incompletely erased local data. */
internal class AccountCleanupGuard(private val settings: Settings) {
    private val key = "tripventory.account.local-cleanup-required"
    private val accountKey = "tripventory.account.local-cleanup-account"

    fun blocked(): Boolean = runCatching { settings.getBoolean(key, false) }.getOrDefault(true)

    /** Whose local data is still to be removed, so that the next start can finish an interrupted cleanup. */
    fun erasedAccount(): String? = runCatching { settings.getStringOrNull(accountKey) }.getOrNull()

    /** Returns the safe in-process state even when a local write fails. */
    fun setBlocked(required: Boolean, account: String? = null): Boolean {
        val saved = runCatching {
            // The account is known whenever the blocker is set: if lifting it fails, the next start can finish the cleanup.
            if (required) account?.let { settings.putString(accountKey, it) }
            settings.putBoolean(key, required)
            if (!required) settings.remove(accountKey)
        }.isSuccess
        return required || !saved
    }
}

internal enum class AccountCleanup { NONE, RUNNING, FAILED }

/** Remote erasure has succeeded. Mark the blocker first, attempt each local cleanup
 * (including auth termination) and clear the blocker only after all steps succeed. */
internal suspend fun runPostErasureCleanup(
    report: (AccountCleanup) -> Unit,
    vararg steps: suspend () -> Unit,
) = withContext(NonCancellable) {
    report(AccountCleanup.RUNNING)
    var firstFailure: Throwable? = null
    for (step in steps) {
        runCatching { step() }.onFailure { if (firstFailure == null) firstFailure = it }
    }
    firstFailure?.let {
        report(AccountCleanup.FAILED)
        throw it
    }
    report(AccountCleanup.NONE)
}

/** Everything this device keeps for an erased account; also finishes a cleanup that an earlier run could not complete. */
internal suspend fun cleanUpErasedAccount(
    account: String,
    report: (AccountCleanup) -> Unit,
    readCache: OfflineReadCache = OfflineReadCache(namespace = account),
    outbox: OfflineOutbox = OfflineOutbox(namespace = account),
    eraseMotion: suspend () -> Unit = {},
    endSession: suspend () -> Unit,
) = runPostErasureCleanup(
    report,
    { AutoVisitRuntime.erase(account) },
    { readCache.clearAll() },
    { OfflineRegionsRuntime.erase() },
    { outbox.clear() },
    eraseMotion,
    endSession,
)
