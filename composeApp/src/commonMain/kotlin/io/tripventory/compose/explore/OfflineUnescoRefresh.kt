package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock
import kotlin.time.Instant

private const val REFRESH_DELAY_MS = 5_000L

/** Saves the UNESCO collection while connected, so that it opens offline even if it was never expanded. */
@Composable
internal fun OfflineUnescoRefresh(
    api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, language: String, disconnected: Boolean
) {
    LaunchedEffect(api, accountNamespace, language, disconnected) {
        if (disconnected) return@LaunchedEffect
        delay(REFRESH_DELAY_MS)
        refreshOfflineUnesco(readCache, language) { api.listUnescoSights() }
    }
}

/** At most one request a day; an incomplete or failed read keeps the saved copy. */
internal suspend fun refreshOfflineUnesco(
    readCache: OfflineReadCache, language: String, now: Instant = Clock.System.now(),
    fetch: suspend () -> List<SightCatalogItemDto>
) {
    val epoch = readCache.privateReadRevocations.value.accountEpoch
    val saved = readCache.load(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer())
    val today = now.toString().substringBefore('T')
    if (saved != null && saved.isUsableFor(language) && saved.fetchedAt.startsWith(today)) return
    val rows = cancellableRunCatching { fetch() }.getOrNull() ?: return
    // Never write one account's progress after a switch to another.
    currentCoroutineContext().ensureActive()
    if (readCache.privateReadRevocations.value.accountEpoch != epoch || !UnescoProgressCache.isCompleteRoster(rows)) return
    readCache.save(OfflineReadCache.KEY_UNESCO_SIGHTS, UnescoProgressCache.serializer(), UnescoProgressCache(language, now.toString(), rows))
}
