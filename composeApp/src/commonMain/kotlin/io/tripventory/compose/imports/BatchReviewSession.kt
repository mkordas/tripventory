package io.tripventory.compose.imports

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** One login lifetime, never global or persisted. */
internal class BatchReviewSession(private val accountNamespace: String, private val isCurrent: () -> Boolean) {
    data class Snapshot(
        val accountNamespace: String,
        val keys: List<String>,
        val totalDiscoveries: Int,
        val overflow: Boolean,
    )
    private var current: Snapshot? by mutableStateOf(null)
    private var suppression = emptySet<String>()
    private var pendingFamilyId: String? = null

    fun remember(accountNamespace: String, keys: List<String>, totalDiscoveries: Int, overflow: Boolean) {
        if (accountNamespace != this.accountNamespace || !isCurrent()) return
        pendingFamilyId = null
        current = Snapshot(accountNamespace, keys.distinct().take(BATCH_REVIEW_KEY_LIMIT), totalDiscoveries,
            overflow || keys.size > BATCH_REVIEW_KEY_LIMIT || totalDiscoveries > BATCH_REVIEW_KEY_LIMIT)
    }

    fun suppress(accountNamespace: String, keys: Set<String>) {
        if (accountNamespace == this.accountNamespace && isCurrent()) suppression += keys
    }

    fun suppressionKeys(accountNamespace: String): Set<String> =
        suppression.takeIf { accountNamespace == this.accountNamespace && isCurrent() }.orEmpty()

    /** A pre-import HTTP response can arrive after admission of the batch. Preserve every
     *  unobserved suppression key in the durable seen baseline; acknowledge only actual
     *  unlocked tiers included in a successfully stored snapshot. */
    suspend fun publishCabinetSeen(accountNamespace: String, actualUnlocked: Set<String>, store: suspend (Set<String>) -> Boolean): Boolean {
        if (accountNamespace != this.accountNamespace || !isCurrent()) return false
        val pending = suppression
        if (!store(actualUnlocked + pending)) return false
        if (isCurrent()) suppression -= (pending intersect actualUnlocked)
        return true
    }

    fun snapshot(accountNamespace: String): Snapshot? {
        if (!isCurrent()) { clear(); return null }
        return current.takeIf { accountNamespace == this.accountNamespace }
    }

    fun requestFamily(accountNamespace: String, familyId: String) {
        if (snapshot(accountNamespace) != null) pendingFamilyId = familyId
    }

    fun consumeFamily(accountNamespace: String): String? {
        if (snapshot(accountNamespace) == null) return null
        return pendingFamilyId.also { pendingFamilyId = null }
    }

    fun clear(accountNamespace: String? = null) {
        if (accountNamespace == null || this.accountNamespace == accountNamespace) {
            current = null
            pendingFamilyId = null
            suppression = emptySet()
        }
    }
}
