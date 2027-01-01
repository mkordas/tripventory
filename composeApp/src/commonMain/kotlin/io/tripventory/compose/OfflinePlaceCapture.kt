package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.russhwolf.settings.Settings
import io.tripventory.compose.flight.journey.isRejectedJourneyTransport
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.offline.SettingsCacheStorage
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.store.OfflineStorageProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout

// Kept out of App.kt, which has a size guardrail (docs/architecture/STATIC_DATA_STORAGE.md).

private const val PLACE_REFRESH_DELAY_MS = 10_000L
private const val PLACE_REFRESH_TIMEOUT_MS = 90_000L

/** Public World Sets and core cities reference copy, shared across accounts. Lazy until the first offline search. */
@Composable
internal fun rememberPlaceCatalogue(api: TravelDataApi, preferences: Settings): PlaceOfflineCatalogue = remember(api) {
    val store = PlaceLocalStore(previewReferenceStorage(OfflineStorageProvider.cacheStorage(SettingsCacheStorage(preferences))))
    PlaceOfflineCatalogue(store, PlaceCatalogSync({ known -> readPlaceSnapshotTransport { api.placeSnapshot(known) } }, store))
}

// Ktor Wasm emits a plain Error with the typed JsError cause when a browser fetch
// is rejected. Convert only that transport failure at the public catalogue boundary;
// PlaceCatalogSync then preserves any verified copy and cancellation/fatal errors
// retain their normal propagation. Do not blanket-catch Error in bestEffort.
internal suspend fun <T> readPlaceSnapshotTransport(block: suspend () -> T): T = try {
    block()
} catch (error: Error) {
    if (error::class != Error::class || !isRejectedJourneyTransport(error)) throw error
    throw IllegalStateException("Place snapshot request failed", error)
}

/**
 * Background ETag refresh: starts after initial screen loads, bounded in time, fails silently keeping any verified copy.
 * An unchanged snapshot returns HTTP 304 and costs almost nothing.
 */
internal suspend fun PlaceOfflineCatalogue.refreshInBackground() {
    delay(PLACE_REFRESH_DELAY_MS)
    // The browser may have gone offline since the launch effect scheduled this refresh.
    if (OfflineMode.disconnected.value) return
    bestEffort { withTimeout(PLACE_REFRESH_TIMEOUT_MS) { refresh() } }
}

/** Offline place search for Check-Ins, Collections, and Explore Omni-Search. */
internal suspend fun PlaceOfflineCatalogue.searchPlaceDtos(
    query: String,
    entityType: String? = null,
    limit: Int = 20,
    language: String? = null
): List<PlaceDto> = runCatching { search(query, entityType, limit) }
    .getOrDefault(emptyList())
    .map { it.toPlaceDto(language) }

/** Offline city search/pick for Trip stops only; never a city stat (OD-11). */
internal suspend fun PlaceOfflineCatalogue.searchCityDtos(
    query: String,
    limit: Int = 12,
    language: String? = null
): List<PlaceDto> = runCatching { searchCities(query, limit) }
    .getOrDefault(emptyList())
    .map { it.toPlaceDto(language) }
