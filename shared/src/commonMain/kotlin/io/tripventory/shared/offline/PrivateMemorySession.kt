package io.tripventory.shared.offline

import io.tripventory.shared.api.PrivateMemoriesDto
import io.tripventory.shared.api.PrivateMemoryDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * One UI session, confined to its owning dispatcher. Offline reads use only server projections.
 * Clear on sign-out, account change or erasure. Never put private text in Settings or the outbox.
 */
class PrivateMemorySession {
    private var owner: String? = null
    private var currentRequest: Any? = null
    private var snapshot: List<PrivateMemoryDto> = emptyList()

    fun clear() {
        owner = null
        currentRequest = null
        snapshot = emptyList()
    }

    fun offline(userId: String): List<PrivateMemoryDto> =
        if (owner == userId) snapshot.toList() else emptyList()

    /** Start before a list refresh. A later refresh or clear invalidates even a same-user response. */
    suspend fun refresh(userId: String, load: suspend () -> PrivateMemoriesDto): Boolean {
        require(userId.isNotBlank())
        if (owner != userId) clear()
        owner = userId
        val request = Any()
        currentRequest = request
        try {
            val result = load()
            currentCoroutineContext().ensureActive()
            if (request !== currentRequest) return false
            if (result.userId != owner || result.entries.any { it.locked != (it.content == null) }) {
                clear()
                return false
            }
            snapshot = result.entries.toList()
            return true
        } finally {
            if (currentRequest === request) currentRequest = null
        }
    }
}
