package io.tripventory.compose.timeline

import androidx.compose.runtime.staticCompositionLocalOf
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.isAuthoritativeDenial
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import io.tripventory.shared.offline.ON_THIS_DAY_CONTENT_SCOPE
import io.tripventory.shared.offline.grantOnThisDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Both actual consumers use the same owner-bound receipt lane, rather than racing a denied cache. */
internal class OnThisDayReader(private val cache: OfflineReadCache, private val scope: CoroutineScope) {
    private val mutex = Mutex()

    suspend fun read(
        date: String,
        firstPage: Boolean,
        persistFirstPage: Boolean,
        explicitRetry: Boolean,
        ownerCurrent: () -> Boolean,
        sourceCurrent: () -> Boolean,
        fetch: suspend () -> OnThisDayPageDto,
    ): OnThisDayPageDto {
        val key = OfflineReadCache.KEY_ON_THIS_DAY
        val started = cache.privateReadRevocations.value
        val epoch = started.accountEpoch
        fun owned() = ownerCurrent() && cache.privateReadRevocations.value.accountEpoch == epoch
        fun current() = owned() && started.currentFor(cache.privateReadRevocations.value, ON_THIS_DAY_CONTENT_SCOPE) && sourceCurrent()
        return scope.async {
            mutex.withLock<Result<OnThisDayPageDto>> {
                if (!owned()) return@withLock Result.failure(CancellationException("On This Day owner retired"))
                // A joined request must observe a real earlier refusal, not replay it.
                if (cache.privateReadDenied(key) && (!firstPage || !explicitRetry))
                    return@withLock Result.failure(ApiCallException(403, ""))
                if (!current()) return@withLock Result.failure(CancellationException("On This Day request retired"))
                val attempt = cache.beginPrivateRead(key)
                val result = try { Result.success(fetch()) }
                catch (cancelled: CancellationException) { Result.failure(cancelled) }
                catch (failure: Throwable) { Result.failure(failure) }
                if (isAuthoritativeDenial(result.exceptionOrNull())) {
                    // A real refusal is authoritative for the owner even after the visible card closes.
                    withContext(NonCancellable) {
                        if (owned() && cache.currentPrivateRead(key, attempt))
                            cache.resolvePrivateRead(key, attempt, false, evictOnFailure = listOf(key))
                    }
                    return@withLock result
                }
                currentCoroutineContext().ensureActive()
                val page = result.getOrElse { return@withLock result }
                if (!current() || !cache.currentPrivateRead(key, attempt))
                    return@withLock Result.failure(CancellationException("On This Day request retired"))
                if (page.date != date) return@withLock Result.failure(IllegalStateException("Mismatched On This Day date"))
                val granted = if (firstPage && persistFirstPage) cache.grantOnThisDay(attempt, page, ::current)
                    else cache.resolvePrivateRead(key, attempt, true, grantCurrent = ::current)
                if (!granted || !current() || cache.privateReadDenied(key))
                    return@withLock Result.failure(CancellationException("On This Day grant retired"))
                result
            }
        }.await().getOrThrow()
    }
}

internal val LocalOnThisDayReader = staticCompositionLocalOf<OnThisDayReader?> { null }

internal val onThisDaySourceScopes = setOf(
    ON_THIS_DAY_CONTENT_SCOPE,
    OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_FLIGHT_BRIEFING_HISTORY_SCOPE, OfflineReadCache.KEY_VISITS,
    OfflineReadCache.KEY_VISIT_TIMELINE, OfflineReadCache.KEY_ROAD_TRIPS,
)

internal fun onThisDaySourceCurrent(cache: OfflineReadCache?, stamp: PrivateReadRevocations?): Boolean =
    cache == null || (stamp != null && stamp.accountEpoch == cache.privateReadRevocations.value.accountEpoch &&
        onThisDaySourceScopes.all { !cache.privateReadDenied(it) && stamp.currentFor(cache.privateReadRevocations.value, it) })

internal fun onThisDayVisible(cache: OfflineReadCache?, stamp: PrivateReadRevocations?): Boolean =
    onThisDaySourceCurrent(cache, stamp) && (cache == null ||
        (!cache.privateReadDenied(OfflineReadCache.KEY_ON_THIS_DAY) &&
            stamp?.currentFor(cache.privateReadRevocations.value, OfflineReadCache.KEY_ON_THIS_DAY) == true))
