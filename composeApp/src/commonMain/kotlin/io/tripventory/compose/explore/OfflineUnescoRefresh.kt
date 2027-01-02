package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.OfflineMode
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.compose.story.LocalStoryScope
import io.tripventory.compose.story.StoryScope
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.api.ExploreStateDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.time.Clock
import kotlin.time.Instant

private const val REFRESH_DELAY_MS = 5_000L
private const val KEY = OfflineReadCache.KEY_UNESCO_SIGHTS

internal data class UnescoReadState(val snapshot: UnescoProgressCache?, val stamp: PrivateReadRevocations,
    val fresh: Boolean = false, val error: Throwable? = null)

/** One account/login/language reader serves background prefetch and every foreground consumer.
 * Only the latest authority attempt may publish private visited state. */
internal class UnescoReader(
    private val readCache: OfflineReadCache, private val language: String,
    private val ownerCurrent: () -> Boolean = { true },
    private val fetch: (suspend () -> List<SightCatalogItemDto>)?,
    private val disconnected: () -> Boolean = { OfflineMode.disconnected.value },
) {
    private val ownerEpoch = readCache.privateReadRevocations.value.accountEpoch
    private fun owns() = ownerCurrent() && readCache.privateReadRevocations.value.accountEpoch == ownerEpoch
    private fun saved() = if (!owns() || readCache.privateReadDenied(KEY)) null else
        readCache.load(KEY, UnescoProgressCache.serializer())?.takeIf { it.isUsableFor(language) }
    private fun stateOf(snapshot: UnescoProgressCache?, fresh: Boolean = false, error: Throwable? = null) =
        UnescoReadState(snapshot, readCache.privateReadRevocations.value, fresh, error)
    private val _state = MutableStateFlow(stateOf(saved()))
    val state = _state.asStateFlow()
    private var foregroundReads = 0

    fun visible(value: UnescoReadState): UnescoReadState = if (!owns() || readCache.privateReadDenied(KEY) ||
        !value.stamp.currentFor(readCache.privateReadRevocations.value, KEY))
        value.copy(snapshot = null, fresh = false) else value

    // Prefer an authorized in-memory result over older/missing disk bytes when
    // persistence failed. Revocation and owner retirement fence both sources.
    private fun lastAuthorized() = visible(_state.value).snapshot ?: saved()

    suspend fun refresh(foreground: Boolean, now: Instant = Clock.System.now()) {
        if (!owns()) return
        if (disconnected()) {
            _state.value = stateOf(lastAuthorized(), error = _state.value.error.takeIf { readCache.privateReadDenied(KEY) })
            return
        }
        val request = fetch ?: return
        if (!foreground) {
            if (foregroundReads != 0) return
            val last = saved()
            if (last != null && last.fetchedAt.startsWith(now.toString().substringBefore('T'))) return
        } else foregroundReads++
        try {
            val attempt = readCache.beginPrivateRead(KEY)
            val stamp = readCache.privateReadRevocations.value
            fun current() = owns() && readCache.currentPrivateRead(KEY, attempt) &&
                stamp.currentFor(readCache.privateReadRevocations.value, KEY)
            if (!current()) return
            val result = cancellableRunCatching { request() }
            currentCoroutineContext().ensureActive()
            if (!current()) return
            val failure = result.exceptionOrNull()
            if (isAuthoritativeDenial(failure)) {
                // Hide the private roster before any storage suspension; ordinary IO is not revocation.
                _state.value = stateOf(null, error = failure)
                readCache.resolvePrivateRead(KEY, attempt, false, listOf(KEY))
                return
            }
            val rows = result.getOrNull()
            if (rows == null || !UnescoProgressCache.isCompleteRoster(rows)) {
                _state.value = stateOf(lastAuthorized(), error = failure ?: IllegalStateException("Incomplete UNESCO collection response"))
                return
            }
            val fresh = UnescoProgressCache(language, now.toString(), rows)
            if (readCache.grantUnescoSights(attempt, fresh, ::current) && current()) {
                _state.value = stateOf(fresh, fresh = true)
            } else if (current()) _state.value = stateOf(lastAuthorized(), error = _state.value.error.takeIf { readCache.privateReadDenied(KEY) })
        } finally {
            if (foreground) foregroundReads--
        }
    }
}

internal fun unescoReader(api: TravelDataApi, readCache: OfflineReadCache, language: String, scope: StoryScope?): UnescoReader {
    // Reuse the existing exact-login transport binding (before token, 401 retry,
    // and response) rather than falling back to an unscoped authenticated GET.
    val bound = if (scope == null) api else scope.reviewApi(api)
    return UnescoReader(readCache, language, ownerCurrent = { scope?.current() != false }, fetch = bound?.let { it::listUnescoSights })
}

internal val LocalUnescoReader = staticCompositionLocalOf<UnescoReader?> { null }

@Composable
internal fun rememberUnescoReader(api: TravelDataApi, readCache: OfflineReadCache, language: String): UnescoReader {
    val supplied = LocalUnescoReader.current
    val scope = LocalStoryScope.current
    return supplied ?: remember(api, readCache, language, scope) { unescoReader(api, readCache, language, scope) }
}

/** Saves while connected, even if the user never expands the collection. */
@Composable
internal fun OfflineUnescoRefresh(reader: UnescoReader, disconnected: Boolean) {
    LaunchedEffect(reader, disconnected) {
        if (disconnected) return@LaunchedEffect
        delay(REFRESH_DELAY_MS)
        reader.refresh(foreground = false)
    }
}

/** Fetches the visit state once, so that the country ledger works offline even if it was never scrolled into view. */
@Composable
internal fun OfflineAtlasStateRefresh(store: ExploreStateStore, readCache: OfflineReadCache, disconnected: Boolean) {
    LaunchedEffect(store, disconnected) {
        if (disconnected) return@LaunchedEffect
        delay(REFRESH_DELAY_MS)
        if (readCache.load(OfflineReadCache.KEY_EXPLORE_STATE, ExploreStateDto.serializer()) != null) return@LaunchedEffect
        cancellableRunCatching { store.refresh() }
    }
}

/** Compatibility for focused deterministic tests of the daily refresh. */
internal suspend fun refreshOfflineUnesco(
    readCache: OfflineReadCache, language: String, now: Instant = Clock.System.now(),
    fetch: suspend () -> List<SightCatalogItemDto>,
) = UnescoReader(readCache, language, fetch = fetch, disconnected = { false }).refresh(foreground = false, now = now)
