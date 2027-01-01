package io.tripventory.shared.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** The UI uncertainty belongs to one exact active read, not a generic failed write.
 * A new read, revocation or account reset retires older pending status without
 * clearing any actual disk/quota failure. */
internal class OverviewReceiptTracker {
    private val pending = MutableStateFlow<Map<String, Long>>(emptyMap())
    val state = pending.asStateFlow()

    fun begin(key: String) { pending.update { it - key } }
    fun mark(attempt: OverviewReadAttempt) {
        pending.update { it + (attempt.identity.key to attempt.generation) }
    }
    fun settled(attempt: OverviewReadAttempt) {
        pending.update {
            if (it[attempt.identity.key] == attempt.generation) it - attempt.identity.key else it
        }
    }
    fun revoke(scope: String) {
        if (scope == OVERVIEW_READ_SCOPE) pending.value = emptyMap()
        else if (overviewPeriodStorageKey(scope)) begin(scope)
    }
    fun reset() { pending.value = emptyMap() }
}
