package io.tripventory.compose.countryprofile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.tripventory.compose.TravelDataApi
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.countryprofile.FxRatesResponseDto
import io.tripventory.shared.countryprofile.MentalFxEngine
import io.tripventory.shared.countryprofile.MentalFxHint
import io.tripventory.shared.countryprofile.SupportedFiatCurrencies
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.coroutines.delay
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.time.Clock
import kotlin.time.Instant

private const val REFRESH_DELAY_MS = 3_000L
private const val FX_TABLE_KEY = OfflineReadCache.KEY_FX_HOME_TABLE

/** Quietly keeps the saved table current once the first screens have loaded. */
@Composable
internal fun OfflineFxRefresh(api: TravelDataApi, readCache: OfflineReadCache, accountNamespace: String, disconnected: Boolean) {
    LaunchedEffect(api, readCache, accountNamespace, disconnected) {
        if (disconnected) return@LaunchedEffect
        val epoch = readCache.privateReadRevocations.value.accountEpoch
        delay(REFRESH_DELAY_MS)
        val home = cancellableRunCatching { api.getTravellerSettings() }.getOrNull()?.referenceCurrency
        currentCoroutineContext().ensureActive()
        if (home != null && readCache.privateReadRevocations.value.accountEpoch == epoch) {
            refreshOfflineFxRates(readCache, home) { api.fxRates(home, SupportedFiatCurrencies.ALL - home) }
        }
    }
}

/**
 * Saves one table of every currency against the home currency, so that a country never opened before
 * still has a rate after landing without a connection. At most one request a day.
 */
internal suspend fun refreshOfflineFxRates(
    readCache: OfflineReadCache, home: String, now: Instant = Clock.System.now(),
    fetchRates: suspend () -> FxRatesResponseDto?,
) {
    val epoch = readCache.privateReadRevocations.value.accountEpoch
    val saved = readCache.load(FX_TABLE_KEY, FxRatesResponseDto.serializer())
    val today = now.toString().substringBefore('T')
    if (saved != null && saved.base == home && saved.retrievedAt?.startsWith(today) == true) return
    val fresh = cancellableRunCatching { fetchRates() }.getOrNull()
    currentCoroutineContext().ensureActive()
    if (readCache.privateReadRevocations.value.accountEpoch != epoch) return
    if (fresh == null || !fresh.base.equals(home, ignoreCase = true) || fresh.rows.isEmpty()) return
    val verified = fresh.rows.filter { row ->
        row.base.equals(home, ignoreCase = true) && row.rate.isFinite() && row.rate > 0.0 &&
            SupportedFiatCurrencies.isSupported(row.quote)
    }
    if (verified.isEmpty()) return
    readCache.save(FX_TABLE_KEY, FxRatesResponseDto.serializer(), fresh.copy(base = home, rows = verified, retrievedAt = now.toString()))
}

internal fun savedFxHomeCurrency(readCache: OfflineReadCache?): String? =
    readCache?.load(FX_TABLE_KEY, FxRatesResponseDto.serializer())?.base
        ?.takeIf(SupportedFiatCurrencies::isSupported)

/** The saved quote with its publication date; [MentalFxEngine] still hides it once it is too old. */
internal fun offlineFxHint(readCache: OfflineReadCache?, local: String, home: String, now: Instant = Clock.System.now()): MentalFxHint {
    if (local.equals(home, ignoreCase = true)) return MentalFxEngine.evaluate(local, home, 1.0)
    val table = readCache?.load(FX_TABLE_KEY, FxRatesResponseDto.serializer())?.takeIf { it.base.equals(home, ignoreCase = true) }
    val row = table?.rows?.firstOrNull { it.base.equals(home, ignoreCase = true) && it.quote.equals(local, ignoreCase = true) && it.rate.isFinite() && it.rate > 0.0 }
    return MentalFxEngine.evaluate(
        localCurrency = local,
        homeCurrency = home,
        rateHomePerLocal = row?.let { 1.0 / it.rate },
        publicationDate = row?.date,
        provider = row?.provider,
        ageHours = row?.let { quoteAge(it, table.stale, now) },
    )
}
