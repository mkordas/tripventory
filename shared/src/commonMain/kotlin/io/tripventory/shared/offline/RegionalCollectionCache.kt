package io.tripventory.shared.offline

import io.tripventory.shared.api.RegionalCollectionDto
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Account-keyed publication shared by all read-cache handles. */
internal class RegionalCollectionCache(
    private val namespace: String,
    private val hasSnapshot: () -> Boolean,
    private val clear: () -> Unit,
    private val save: (RegionalCollectionDto) -> Unit,
    private val load: () -> RegionalCollectionDto?,
) {
    // Only the current per-account request can publish.
    suspend fun refresh(
        code: String,
        fetch: suspend () -> RegionalCollectionDto,
    ): RegionalCollectionDto? {
        val request = Any()
        regionalReads.update { it + (namespace to request) }
        try {
            val result = fetch()
            currentCoroutineContext().ensureActive()
            return regionalPublication.withLock {
                if (regionalReads.value[namespace] !== request) return@withLock null
                require(result.code == code)
                if (result.state == "UNAVAILABLE" || result.edition == null) {
                    clear()
                } else {
                    // Never persist owner-only navigation links.
                    val snapshot = result.copy(members = result.members.map { it.copy(evidence = emptyList()) })
                    save(snapshot)
                }
                // Undo publication invalidated during a synchronous write.
                if (regionalReads.value[namespace] !== request) {
                    clear()
                    return@withLock null
                }
                result
            }
        } finally {
            regionalReads.update { if (it[namespace] === request) it - namespace else it }
        }
    }

    fun invalidate() {
        regionalReads.update { if (namespace in it) it - namespace else it }
        if (hasSnapshot()) clear()
    }

    fun retireRequest() { regionalReads.update { it - namespace } }

    fun cached(code: String, edition: String): RegionalCollectionDto? {
        if (!regionalPublication.tryLock()) return null
        return try {
            load()
                ?.takeIf { it.code == code && it.edition == edition }
        } finally {
            regionalPublication.unlock()
        }
    }

    private companion object {
        private val regionalPublication = Mutex()
        private val regionalReads = MutableStateFlow<Map<String, Any>>(emptyMap())
    }
}
