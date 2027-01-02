package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.russhwolf.settings.Settings
import io.tripventory.compose.flight.journey.isRejectedJourneyTransport
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.shared.api.PlaceSnapshotEntryDto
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
): List<PlaceDto> = cancellableRunCatching { search(query, entityType, limit) }
    .getOrDefault(emptyList()).localizedPlaceDtos(language)

/** Offline city search/pick for Trip stops only; never a city stat (OD-11). */
internal suspend fun PlaceOfflineCatalogue.searchCityDtos(
    query: String,
    limit: Int = 12,
    language: String? = null
): List<PlaceDto> = cancellableRunCatching { searchCities(query, limit) }
    .getOrDefault(emptyList()).localizedPlaceDtos(language)

private suspend fun List<PlaceSnapshotEntryDto>.localizedPlaceDtos(language: String?): List<PlaceDto> {
    if (isEmpty() || language == null) return map { it.toPlaceDto(language) }
    val locale = UiLanguages.fromTag(language)
    // These are already bundled, not a network request. Preserve the catalogue's
    // original label if a territory key is absent or resource loading fails.
    val names = cancellableRunCatching {
        TerritoryNames.ensureLoaded(locale)
        TerritoryNames.allFor(locale)
    }.getOrDefault(emptyMap())
    return map { it.toLocalizedPlaceDto(locale.code, names) }
}

internal fun PlaceSnapshotEntryDto.toLocalizedPlaceDto(language: String, territoryNames: Map<String, String>): PlaceDto {
    val keys = explore?.countryIso3s.orEmpty().ifEmpty { listOfNotNull(countryIso3) }.distinct()
    val localizedCountries = keys.mapNotNull { territoryNames[it] }
    val localized = toPlaceDto(language)
    return if (keys.isNotEmpty() && localizedCountries.size == keys.size) {
        localized.copy(countryName = localizedCountries.joinToString(", "))
    } else localized
}
