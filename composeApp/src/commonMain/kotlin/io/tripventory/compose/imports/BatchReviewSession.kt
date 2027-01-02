package io.tripventory.compose.imports

/**
 * Session-only discovery keys for cabinet review (TV-332). Never persisted: restore, retry and
 * account switch drop the selection so the ordinary cabinet stays labelled as current.
 */
internal object BatchReviewSession {
    data class Snapshot(
        val accountNamespace: String,
        val keys: List<String>,
        val totalDiscoveries: Int,
        val overflow: Boolean,
    )

    private var current: Snapshot? = null
    private var pendingFamilyId: String? = null

    fun remember(accountNamespace: String, keys: List<String>, totalDiscoveries: Int, overflow: Boolean) {
        current = Snapshot(
            accountNamespace = accountNamespace,
            keys = keys.distinct(),
            totalDiscoveries = totalDiscoveries,
            overflow = overflow || keys.size > BATCH_REVIEW_KEY_LIMIT || totalDiscoveries > BATCH_REVIEW_KEY_LIMIT,
        )
    }

    fun snapshot(accountNamespace: String): Snapshot? {
        val snapshot = current ?: return null
        if (snapshot.accountNamespace != accountNamespace) {
            current = null
            pendingFamilyId = null
            return null
        }
        return snapshot
    }

    fun requestFamily(accountNamespace: String, familyId: String) {
        if (current?.accountNamespace == accountNamespace || current == null) {
            pendingFamilyId = familyId
        }
    }

    fun consumeFamily(accountNamespace: String): String? {
        snapshot(accountNamespace)
        val familyId = pendingFamilyId
        pendingFamilyId = null
        return familyId
    }

    fun clear(accountNamespace: String? = null) {
        if (accountNamespace == null || current?.accountNamespace == accountNamespace) {
            current = null
            pendingFamilyId = null
        }
    }
}
