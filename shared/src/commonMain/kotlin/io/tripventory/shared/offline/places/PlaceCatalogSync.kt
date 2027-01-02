package io.tripventory.shared.offline.places

import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.offline.store.LocalWriteResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** Result of asking the server for the offline places snapshot (`GET /api/v1/places/snapshot`). */
sealed interface PlaceSnapshotFetch {
    /** The server confirmed via `If-None-Match` (HTTP 304) that the local copy is current. */
    data object NotModified : PlaceSnapshotFetch
    data class Updated(val snapshot: PlaceSnapshotDto) : PlaceSnapshotFetch
}

fun interface PlaceSnapshotSource {
    /** @param knownVersion ETag version of the verified local copy, or null when no valid local copy exists. */
    suspend fun fetch(knownVersion: String?): PlaceSnapshotFetch
}

sealed interface PlaceRefreshResult {
    data class Updated(val version: String, val count: Int) : PlaceRefreshResult
    data class Unchanged(val version: String) : PlaceRefreshResult
    /** Storage refused the snapshot because device/browser quota was exceeded; any previous copy was kept. */
    data object QuotaExceeded : PlaceRefreshResult
    /** The local copy, if any, was kept as it was. */
    data class Failed(val reason: String) : PlaceRefreshResult
}

/**
 * Keeps the local World Sets and core cities copy current via ETag (`If-None-Match`) sync.
 *
 * A verified local copy is only replaced by a complete, successfully stored one. An empty snapshot never replaces
 * a non-empty local copy, and refreshes are serialized via [lock].
 */
class PlaceCatalogSync(
    private val source: PlaceSnapshotSource,
    private val store: PlaceLocalStore
) {
    private val lock = Mutex()

    suspend fun refresh(): PlaceRefreshResult = lock.withLock { refreshLocked(store.load()) }

    /** Fetch on demand only when there is no verified, usable local copy. */
    suspend fun ensureAvailable(): PlaceRefreshResult = lock.withLock {
        val local = store.load()
        if (local != null && local.places.isNotEmpty()) PlaceRefreshResult.Unchanged(local.version)
        else refreshLocked(local)
    }

    private suspend fun refreshLocked(local: PlaceSnapshotDto?): PlaceRefreshResult {
        // Only a verified, complete copy may be advertised in If-None-Match, so a damaged or outdated one self-repairs.
        val complete = local?.takeIf { store.usesCurrentFormat() }
        val fetched = try {
            source.fetch(complete?.version)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return PlaceRefreshResult.Failed(error.message ?: "Place snapshot request failed")
        }
        return when (fetched) {
            PlaceSnapshotFetch.NotModified ->
                local?.let { PlaceRefreshResult.Unchanged(it.version) }
                    ?: PlaceRefreshResult.Failed("Server reported no change but there is no local place copy")
            is PlaceSnapshotFetch.Updated -> {
                val snapshot = fetched.snapshot
                when {
                    (snapshot.exploreEdition != null || local?.exploreEdition != null) && !ExploreCatalogue.hasCompleteEdition(snapshot) ->
                        PlaceRefreshResult.Failed("Refusing an incomplete Explore edition; previous offline copy retained")
                    snapshot.places.isEmpty() && local != null && local.places.isNotEmpty() ->
                        PlaceRefreshResult.Failed("Refusing to replace the place copy with an empty snapshot")
                    snapshot.version == complete?.version -> PlaceRefreshResult.Unchanged(snapshot.version)
                    else -> when (val saved = store.save(snapshot)) {
                        LocalWriteResult.Stored -> PlaceRefreshResult.Updated(snapshot.version, snapshot.places.size)
                        LocalWriteResult.QuotaExceeded -> PlaceRefreshResult.QuotaExceeded
                        is LocalWriteResult.Failed -> PlaceRefreshResult.Failed("Could not store the place snapshot: ${saved.reason}")
                    }
                }
            }
        }
    }
}
