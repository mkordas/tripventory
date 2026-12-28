package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.shared.api.TravelAnalyticsDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Shares the Overview's private period index, so sign-out and denial retire these copies with the other figures. */
private fun analyticsKey(period: OverviewPeriod) = "overview_stats_v3_analytics_${period.encode()}"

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
    val key = analyticsKey(period)
    val denials by readCache.privateReadDenials.collectAsState()
    val disconnected by OfflineMode.disconnected.collectAsState()
    fun denied() = readCache.privateReadDenied("overview-stats") || readCache.privateReadDenied(key)
    var loaded by remember(accountNamespace, readCache, key) {
        mutableStateOf(readCache.load(key, TravelAnalyticsDto.serializer()).takeUnless { denied() })
    }
    LaunchedEffect(api, accountNamespace, readCache, key, compare, refreshKey, disconnected) {
        if (disconnected) return@LaunchedEffect
        val attempt = readCache.beginPrivateRead(key)
        val zone = runCatching { platformTimeZoneId() }.getOrDefault("UTC")
        val response = cancellableRunCatching { api.travelAnalytics(period.request(), compare, zone) }
        currentCoroutineContext().ensureActive()
        if (!readCache.currentPrivateRead(key, attempt)) return@LaunchedEffect
        val fresh = response.getOrNull()
        if (fresh != null) {
            if (!readCache.resolvePrivateRead(key, attempt, true, listOf(key))) return@LaunchedEffect
            if (denied()) return@LaunchedEffect
            loaded = fresh
            readCache.saveOverviewPeriod(key, TravelAnalyticsDto.serializer(), fresh)
        } else if (isAuthoritativeDenial(response.exceptionOrNull())) {
            loaded = null
            readCache.resolvePrivateRead(key, attempt, false, listOf(key))
        }
    }
    return loaded.takeUnless { "overview-stats" in denials || key in denials }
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
