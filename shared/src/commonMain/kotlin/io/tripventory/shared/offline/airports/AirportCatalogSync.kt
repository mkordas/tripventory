package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/** Result of asking the server for the airport snapshot. */
sealed interface AirportSnapshotFetch {
    /** The server confirmed that the version the client already has is current. */
    data object NotModified : AirportSnapshotFetch
    data class Updated(val snapshot: AirportSnapshotDto) : AirportSnapshotFetch
}

fun interface AirportSnapshotSource {
    /** @param knownVersion version of the verified local copy, or null when there is none. */
    suspend fun fetch(knownVersion: String?): AirportSnapshotFetch
}

sealed interface AirportRefreshResult {
    data class Updated(val version: String, val count: Int) : AirportRefreshResult
    data class Unchanged(val version: String, val publishedScoresAvailable: Boolean = false) : AirportRefreshResult
    /** The local copy, if any, was kept as it was. */
    data class Failed(val reason: String) : AirportRefreshResult
}

/**
 * Keeps the local airport copy current. A good copy is only replaced by a complete, successfully stored one, and an
 * empty snapshot never replaces a non-empty copy (the catalogue never legitimately loses every airport, so that is
 * treated as a server fault). A client with no copy accepts an empty snapshot as valid. Refreshes are serialized.
 */
class AirportCatalogSync(
    private val source: AirportSnapshotSource,
    private val store: AirportLocalStore
) {
    private val lock = Mutex()

    suspend fun refresh(): AirportRefreshResult = lock.withLock { refreshLocked() }

    private suspend fun refreshLocked(): AirportRefreshResult {
        // Only a verified copy may be reported to the server as current, otherwise a damaged copy would never be repaired.
        val stored = store.loadVerifiedCopy()
        val local = stored?.snapshot
        // An older-format copy stays usable offline, but lacks fields: fetch again even at the same server version.
        val current = stored?.takeIf { it.currentFormat }?.snapshot
        val fetched = try {
            source.fetch(current?.version)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return AirportRefreshResult.Failed(error.message ?: "Airport snapshot request failed")
        }
        return when (fetched) {
            AirportSnapshotFetch.NotModified ->
                current?.let { AirportRefreshResult.Unchanged(it.version, it.publishedScoresAvailable) }
                    ?: AirportRefreshResult.Failed("Server reported no change but there is no local copy")
            is AirportSnapshotFetch.Updated -> {
                val snapshot = fetched.snapshot
                when {
                    snapshot.airports.isEmpty() && local != null && local.airports.isNotEmpty() -> AirportRefreshResult.Failed("Refusing to replace the airport copy with an empty snapshot")
                    current != null && snapshot.version == current.version && snapshot.publishedScoresAvailable == current.publishedScoresAvailable ->
                        AirportRefreshResult.Unchanged(snapshot.version, snapshot.publishedScoresAvailable)
                    !store.save(snapshot) -> AirportRefreshResult.Failed("Could not store the airport snapshot")
                    else -> AirportRefreshResult.Updated(snapshot.version, snapshot.airports.size)
                }
            }
        }
    }
}
