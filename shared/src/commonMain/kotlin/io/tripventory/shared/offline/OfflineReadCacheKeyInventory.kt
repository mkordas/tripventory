package io.tripventory.shared.offline

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Complete, ordered set of cache records retired at account cleanup. Keep the public companion API unchanged. */
internal fun offlineReadCacheKeyInventory(regionalCollectionKey: String): List<String> = listOf(
    OfflineReadCache.KEY_PRIVATE_READ_DENIALS,
    OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS,
    OfflineReadCache.KEY_FLIGHT_BRIEFING_DENIED,
    OfflineReadCache.KEY_FLIGHT_BRIEFINGS,
    OfflineReadCache.KEY_FLIGHT_PACKS,
    OfflineReadCache.KEY_CONNECTION_ACCEPTANCES,
    OfflineReadCache.KEY_DASHBOARD_SUMMARY,
    OfflineReadCache.KEY_FLIGHT_STATISTICS,
    OfflineReadCache.KEY_FLIGHTS,
    OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_COUNTRIES_PROGRESS,
    OfflineReadCache.KEY_COUNTRY_DRAFT,
    OfflineReadCache.KEY_COUNTRY_DIRECTORY,
    OfflineReadCache.KEY_COUNTRY_HISTORY_PROPOSALS,
    OfflineReadCache.KEY_COUNTRY_HISTORY_LOCAL_DRAFTS,
    OfflineReadCache.KEY_COUNTRY_HISTORY_SERVER_PROPOSALS,
    OfflineReadCache.KEY_TOP_SIGHTS,
    OfflineReadCache.KEY_UNESCO_SIGHTS,
    OfflineReadCache.KEY_VISITS,
    OfflineReadCache.KEY_VISIT_TIMELINE,
    OfflineReadCache.KEY_ON_THIS_DAY,
    OfflineReadCache.KEY_MARGIN_NOTE_DAY,
    OfflineReadCache.KEY_COLLECTIONS,
    regionalCollectionKey,
    OfflineReadCache.KEY_ROAD_TRIPS,
    OfflineReadCache.KEY_CSV_IMPORT_BATCH_ID,
    OfflineReadCache.KEY_ICS_IMPORT_BATCH_ID,
    OfflineReadCache.KEY_FLIGHT_IMPORT_COMMIT_RECOVERY,
    OfflineReadCache.KEY_OBSERVED_ELEVATIONS,
    OfflineReadCache.KEY_MAPPA_LIFETIME,
    OfflineReadCache.KEY_ACHIEVEMENTS_SEEN_UNLOCKS,
    OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS,
    OfflineReadCache.KEY_WRAPPED_AIRCRAFT_TIERS,
    OfflineReadCache.KEY_EXPLORE_STATE,
    OfflineReadCache.KEY_RAREST_FINDS,
    OfflineReadCache.KEY_CANDIDATE_PREVIEW,
    OfflineReadCache.KEY_PRIVATE_SIGHT_SCORE_PILOT,
    OfflineReadCache.KEY_EXPERIENCE_INTERESTS,
    OfflineReadCache.KEY_EXPERIENCE_FIT_CONSTRAINTS,
)

internal fun recordRecoveryScopes(): Set<String> = setOf(
    OfflineReadCache.KEY_TOP_SIGHTS,
    OfflineReadCache.KEY_ROAD_TRIPS,
    OfflineReadCache.KEY_OBSERVED_ELEVATIONS,
    OfflineReadCache.KEY_WRAPPED_ACHIEVEMENTS,
    OfflineReadCache.KEY_RAREST_FINDS,
    OfflineReadCache.KEY_ON_THIS_DAY,
)

/** A confirmed page must durably replace any denied anniversary snapshot before its marker is cleared. */
suspend fun OfflineReadCache.grantOnThisDay(attempt: Long, fresh: io.tripventory.shared.api.OnThisDayPageDto, current: () -> Boolean): Boolean =
    grantRecordSource(OfflineReadCache.KEY_ON_THIS_DAY, attempt, io.tripventory.shared.api.OnThisDayPageDto.serializer(), fresh, current)

/** Content invalidation is independent of the authorization attempt. A real late refusal still belongs to the owner. */
const val ON_THIS_DAY_CONTENT_SCOPE = "on-this-day-content"

internal fun MutableStateFlow<PrivateReadRevocations>.retireOnThisDayContent(revision: Long) {
    update { it.copy(scopes = it.scopes + (ON_THIS_DAY_CONTENT_SCOPE to revision)) }
}
