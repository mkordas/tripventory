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

    /** The account's own history including edits still waiting to sync. */
    suspend fun exploreState(): ExploreState
}

class OfflineAutoVisitContextSource(
    private val places: PlaceOfflineCatalogue,
    private val readCache: OfflineReadCache,
    private val outbox: OfflineOutbox,
) : AutoVisitContextSource {
    private var loaded: AutoVisitCatalogue? = null

    override suspend fun catalogue(): AutoVisitCatalogue? {
        // Without a readable queue the account's history is unknown, so nothing can be detected or planned.
        if (runCatching { outbox.pending() }.isFailure) return null
        val stored = places.storedVersion() ?: return null
        loaded?.takeIf { it.catalogue.version == stored }?.let { return it }
        return places.autoVisitCatalogue().also { loaded = it }
    }

    override suspend fun exploreState(): ExploreState = OfflineExploreOverlay.project(
        serverState = readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()),
        outbox = outbox.pending(),
    ).state
}
