package io.tripventory.compose.explore

import io.tripventory.compose.PrivateHistoryProjection
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.compose.explore.map.AtlasTerritoryOptions
import io.tripventory.shared.api.CountryProgressDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal val exploreCountryProjectionKeys = listOf(OfflineReadCache.KEY_COUNTRIES_PROGRESS)

internal fun cachedExploreCountryProjection(cache: OfflineReadCache): PrivateHistoryProjection<CountryProgressDto>? {
    val stamp = cache.privateReadRevocations.value
    val value = cache.load(OfflineReadCache.KEY_COUNTRIES_PROGRESS, CountryProgressDto.serializer()) ?: return null
    return PrivateHistoryProjection(cache, stamp, value).takeIf { it.visible(cache, exploreCountryProjectionKeys) != null }
}

/** Only an authoritative current read can grant the account's private map-country projection. */
internal suspend fun refreshExploreCountryProjection(
    cache: OfflineReadCache,
    load: suspend () -> CountryProgressDto,
): PrivateHistoryProjection<CountryProgressDto>? {
    val key = OfflineReadCache.KEY_COUNTRIES_PROGRESS
    val attempt = cache.beginPrivateRead(key)
    val result = cancellableRunCatching { load() }
    currentCoroutineContext().ensureActive()
    if (!cache.currentPrivateRead(key, attempt)) return null
    val fresh = result.getOrNull()
    if (fresh != null) {
        if (!cache.resolvePrivateRead(key, attempt, true, listOf(key))) return null
        currentCoroutineContext().ensureActive()
        if (!cache.currentPrivateRead(key, attempt) || cache.privateReadDenied(key)) return null
        val projection = PrivateHistoryProjection(cache, cache.privateReadRevocations.value, fresh)
        cache.save(key, CountryProgressDto.serializer(), fresh)
        return projection.takeIf { it.visible(cache, exploreCountryProjectionKeys) != null }
    }
    if (isAuthoritativeDenial(result.exceptionOrNull())) {
        // resolvePrivateRead revokes and evicts this exact key before suspension.
        // A trailing remove could erase a newer grant that completed while persistence drained.
        cache.resolvePrivateRead(key, attempt, false, listOf(key))
    }
    return null
}

/** Render-only derivation; the retained account ViewModel never stores private country highlights. */
internal fun ExploreUiState.withCountryProjection(progress: CountryProgressDto?): ExploreUiState {
    if (progress == null) return copy(
        visitedCountryKeys = emptySet(),
        countryNamesByIso3 = emptyMap(),
        territoryOptions = AtlasTerritoryOptions(),
    )
    val selection = CountryCategorySelection.fromProgress(progress)
    val visited = progress.countries
        .filter { it.visited && selection.isCounted(it) }
        .mapNotNullTo(HashSet()) { it.mapKey.takeIf(String::isNotBlank) }
    return copy(
        visitedCountryKeys = visited,
        countryNamesByIso3 = progress.countries.mapNotNull { country ->
            country.isoAlpha3?.let { it.uppercase() to country.name }
        }.toMap(),
        territoryOptions = AtlasTerritoryOptions(
            includeUkConstituents = selection.includeUkConstituents,
            isoExpandedGroups = selection.isoExpandedGroups,
            includeDisputedOverlays = selection.includeDisputedOverlays,
        ),
    )
}
