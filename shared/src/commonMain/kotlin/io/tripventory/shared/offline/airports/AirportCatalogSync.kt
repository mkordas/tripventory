package io.tripventory.shared.offline.airports

import io.tripventory.shared.api.AirportSnapshotDto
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
    data class Unchanged(val version: String) : AirportRefreshResult
    /** The local copy, if any, was kept as it was. */
    data class Failed(val reason: String) : AirportRefreshResult
}

/** Keeps the local airport copy current. It only ever replaces a good copy with a complete, non-empty, successfully stored one. */
class AirportCatalogSync(
    private val source: AirportSnapshotSource,
    private val store: AirportLocalStore
) {
    suspend fun refresh(): AirportRefreshResult {
        // Only a verified copy may be reported to the server as current, otherwise a damaged copy would never be repaired.
        val local = store.load()
        val fetched = try {
            source.fetch(local?.version)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            return AirportRefreshResult.Failed(error.message ?: "Airport snapshot request failed")
        }
        return when (fetched) {
            AirportSnapshotFetch.NotModified ->
                local?.let { AirportRefreshResult.Unchanged(it.version) }
                    ?: AirportRefreshResult.Failed("Server reported no change but there is no local copy")
            is AirportSnapshotFetch.Updated -> {
                val snapshot = fetched.snapshot
                when {
                    snapshot.airports.isEmpty() -> AirportRefreshResult.Failed("Refusing to replace the airport copy with an empty snapshot")
                    snapshot.version == local?.version -> AirportRefreshResult.Unchanged(snapshot.version)
                    !store.save(snapshot) -> AirportRefreshResult.Failed("Could not store the airport snapshot")
                    else -> AirportRefreshResult.Updated(snapshot.version, snapshot.airports.size)
                }
            }
        }
    }
}
