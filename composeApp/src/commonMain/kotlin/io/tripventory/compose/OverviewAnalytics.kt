package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.OverviewReadIdentity
import io.tripventory.shared.offline.OverviewReadGrant
import io.tripventory.shared.offline.grantOverviewAnalytics
import io.tripventory.shared.offline.persistOwnedOverview
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
import io.tripventory.compose.story.LocalStoryScope
import kotlinx.coroutines.launch
import kotlin.time.Clock
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Shares the Overview's private period index, so sign-out and denial retire these copies with the other figures. */
internal fun OverviewPeriod.analyticsPeriod(): AnalyticsPeriod = when (this) {
    OverviewPeriod.AllTime -> AnalyticsPeriod.Lifetime
    is OverviewPeriod.Year -> AnalyticsPeriod.Year(year)
    is OverviewPeriod.Month -> AnalyticsPeriod.Month(year, month)
    is OverviewPeriod.Range -> AnalyticsPeriod.Range(from, to)
    is OverviewPeriod.Through -> AnalyticsPeriod.Through(year)
}

/**
 * The server's period figures (TV-1136) with their last offline copy. Null means unknown: nothing was ever loaded, or the
 * account may no longer read it. Figures of another period are never returned.
 */
@Composable
internal fun rememberTravelAnalytics(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    period: OverviewPeriod,
    compare: Boolean,
    refreshKey: Any?,
): TravelAnalyticsDto? {
    val identity = OverviewReadIdentity.Analytics(period.analyticsPeriod(), compare, Clock.System.todayIn(TimeZone.currentSystemDefault()))
    val key = identity.key
    val owner = LocalStoryScope.current
    val routeScope = rememberCoroutineScope()
    val receiptScope = LocalOverviewReceiptScope.current ?: routeScope
    val readApi = remember(api, owner) { if (owner == null) api else owner.reviewApi(api) }
    val denials by readCache.privateReadDenials.collectAsState()
    val revocations by readCache.privateReadRevocations.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    fun ownerCurrent() = owner?.current() != false
    fun denied() = readCache.privateReadDenied("overview-stats") || readCache.privateReadDenied(key)
    var stamp by remember(accountNamespace, readCache, key, owner) { mutableStateOf(readCache.privateReadRevocations.value) }
    var loaded by remember(accountNamespace, readCache, key, owner) {
        mutableStateOf(readCache.load(key, TravelAnalyticsDto.serializer())
            ?.takeIf { identity.matches(it, cached = true) && ownerCurrent() && !denied() })
    }
    LaunchedEffect(readApi, accountNamespace, readCache, key, compare, refreshKey, disconnected, "overview-stats" in denials) {
        if (disconnected || readApi == null || !ownerCurrent()) return@LaunchedEffect
        val attempt = readCache.beginOverviewRead(identity)
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val response = cancellableRunCatching { readApi.travelAnalytics(period.request(), compare, zone) }
        currentCoroutineContext().ensureActive()
        if (!ownerCurrent() || !readCache.currentOverviewRead(attempt)) return@LaunchedEffect
        val fresh = response.getOrNull()
        if (fresh != null) {
            val grant = readCache.grantOverviewAnalytics(attempt, fresh, ::ownerCurrent)
            if (grant == OverviewReadGrant.Rejected || denied() || !ownerCurrent() || !readCache.currentOverviewRead(attempt)) return@LaunchedEffect
            stamp = readCache.privateReadRevocations.value
            loaded = fresh
            if (grant == OverviewReadGrant.Ordinary)
                readCache.persistOwnedOverview(attempt, fresh, ::ownerCurrent) { observe -> receiptScope.launch { observe() } }
        } else if (isAuthoritativeDenial(response.exceptionOrNull())) {
            loaded = null
            readCache.denyOverviewRead(attempt, ::ownerCurrent)
        }
    }
    return loaded.takeIf { ownerCurrent() && !denied() && "overview-stats" !in denials && key !in denials &&
        stamp.currentFor(revocations, "overview-stats") && stamp.currentFor(revocations, key) }

}

/** The all-time figures while the Overview is on screen; null elsewhere, without a request. */
@Composable
internal fun rememberOverviewLifetime(
    api: TravelDataApi,
    readCache: OfflineReadCache,
    accountNamespace: String,
    visible: Boolean,
    refreshKey: Any?,
): TravelAnalyticsDto? =
    if (visible) rememberTravelAnalytics(api, readCache, accountNamespace, OverviewPeriod.AllTime, compare = false, refreshKey)
    else null
