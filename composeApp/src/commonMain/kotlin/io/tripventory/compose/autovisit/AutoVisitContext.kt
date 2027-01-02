package io.tripventory.compose.autovisit

import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.offline.OfflineExploreOverlay
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.places.AutoVisitCatalogue
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue

/** Local facts the detector needs. Everything comes from verified on-device copies, so it works offline and headless. */
interface AutoVisitContextSource {
    /** The current reviewed edition, or null when there is none to trust. */
    suspend fun catalogue(): AutoVisitCatalogue?

    /** A capture lifetime is valid only while its private history authorization remains current. */
    fun historyPermit(): () -> Boolean = { true }
    /** The account's own history including edits still waiting to sync. */
    suspend fun exploreState(): ExploreState
}

internal class AutoVisitHistoryUnavailable : IllegalStateException("Explore history access is unavailable")

class OfflineAutoVisitContextSource(
    private val places: PlaceOfflineCatalogue,
    private val readCache: OfflineReadCache,
    private val outbox: OfflineOutbox,
) : AutoVisitContextSource {
    private var loaded: AutoVisitCatalogue? = null
    private val historyKey = OfflineReadCache.KEY_EXPLORE_STATE
    private val ownerEpoch = readCache.privateReadRevocations.value.accountEpoch

    override fun historyPermit(): () -> Boolean {
        val observed = readCache.privateReadRevocations.value
        val allowedAtStart = ownerEpoch == observed.accountEpoch && !readCache.privateReadDenied(historyKey)
        return {
            allowedAtStart && observed.currentFor(readCache.privateReadRevocations.value, historyKey) &&
                !readCache.privateReadDenied(historyKey)
        }
    }

    override suspend fun catalogue(): AutoVisitCatalogue? {
        val current = historyPermit()
        // Without a readable queue or authorized history, no automatic visit may be inferred.
        if (!current() || runCatching { outbox.pending() }.isFailure || !current()) return null
        val stored = places.storedVersion() ?: return null
        if (!current()) return null
        loaded?.takeIf { it.catalogue.version == stored }?.let { return it }
        val candidate = places.autoVisitCatalogue()
        if (!current()) return null
        return candidate.also { loaded = it }
    }

    override suspend fun exploreState(): ExploreState {
        val current = historyPermit()
        if (!current()) throw AutoVisitHistoryUnavailable()
        val server = readCache.load(historyKey, ExploreStateDto.serializer())
        val pending = outbox.pending()
        if (!current()) throw AutoVisitHistoryUnavailable()
        val state = OfflineExploreOverlay.project(serverState = server, outbox = pending).state
        if (!current()) throw AutoVisitHistoryUnavailable()
        return state
    }
}
