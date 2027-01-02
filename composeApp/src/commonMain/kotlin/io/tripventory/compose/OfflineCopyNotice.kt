package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.DateOnlyReceiptState
import io.tripventory.shared.offline.DateOnlyReceiptStatus
import io.tripventory.shared.offline.store.LocalWriteResult

internal class OfflineCopyStatus(
    private val diagnostic: ((String) -> Unit)? = if (platformIsDevEnvironment()) {
        { message -> println("TV_OFFLINE_COPY " + message) }
    } else null,
) {
    // Diagnostic labels intentionally omit account, period, record ID, payload, and raw exception text.
    private fun scope(key: String): String = when {
        key == OfflineReadCache.KEY_OVERVIEW_PERIOD_KEYS -> "overview-index"
        key.startsWith("overview_stats_v3_") -> "overview-period"
        key == OfflineReadCache.KEY_DATE_ONLY_FLIGHTS -> "date-only"
        key == OfflineReadCache.KEY_FLIGHTS -> "flights"
        key == OfflineReadCache.KEY_COUNTRIES_PROGRESS -> "countries"
        key == OfflineReadCache.KEY_VISIT_TIMELINE || key == OfflineReadCache.KEY_VISITS -> "visits"
        key == OfflineReadCache.KEY_ROAD_TRIPS -> "trips"
        else -> "other"
    }

    private fun outcome(result: LocalWriteResult): String = when (result) {
        LocalWriteResult.Stored -> "stored"
        LocalWriteResult.QuotaExceeded -> "quota"
        is LocalWriteResult.Failed -> when (result.reason) {
            "period-index", "period-index-receipt", "period-index-unconfirmed", "period-index-superseded", "period-index-retired",
            "period-retirement", "period-retirement-receipt", "period-retirement-superseded", "period-retirement-unconfirmed",
            "retired-owner", "account-reset", "denied", "platform-storage-unavailable", "write", "encode",
            "film-witness" -> result.reason
            else -> "other"
        }
    }
    private val failures = mutableStateMapOf<String, LocalWriteResult>()
    private var dateOnlyReceipt by mutableStateOf(DateOnlyReceiptState())
    private var overviewUnconfirmed by mutableStateOf(false)
    fun recordOverviewUnconfirmed(value: Boolean) { overviewUnconfirmed = value }
    fun recordDateOnlyReceipt(receipt: DateOnlyReceiptState) {
        if (dateOnlyReceipt.status != receipt.status) diagnostic?.invoke("scope=date-only outcome=receipt-${receipt.status.name}")
        dateOnlyReceipt = receipt
    }
    var worldmarkRevision by mutableIntStateOf(0)
        private set

    var roadTripRevision = 0L
        private set

    var journeyRevision by mutableIntStateOf(0)
        private set

    val messageKey: String?
        get() = when {
            LocalWriteResult.QuotaExceeded in failures.values -> UiText.OFFLINE_COPY_STORAGE_FULL
            failures.isNotEmpty() || dateOnlyReceipt.status == DateOnlyReceiptStatus.Failed -> UiText.OFFLINE_COPY_FAILED
            overviewUnconfirmed || dateOnlyReceipt.status == DateOnlyReceiptStatus.Unconfirmed -> UiText.OFFLINE_COPY_UNCONFIRMED
            dateOnlyReceipt.status == DateOnlyReceiptStatus.Pending -> UiText.OFFLINE_COPY_PENDING
            else -> null
        }

    fun record(key: String, result: LocalWriteResult) {
        val prior = failures[key]
        if ((result == LocalWriteResult.Stored && prior != null) ||
            (result != LocalWriteResult.Stored && prior != result)) {
            diagnostic?.invoke("scope=${scope(key)} outcome=${outcome(result)}")
        }
        when (result) {
            LocalWriteResult.Stored -> {
                failures.remove(key)
                if (key == OfflineReadCache.KEY_ROAD_TRIPS) roadTripRevision++
                if (key == OfflineReadCache.KEY_FLIGHTS || key == OfflineReadCache.KEY_ROAD_TRIPS ||
                    key == OfflineReadCache.KEY_VISIT_TIMELINE) journeyRevision++
                if (key in setOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, OfflineReadCache.KEY_VISITS, OfflineReadCache.KEY_COUNTRIES_PROGRESS,
                        OfflineReadCache.KEY_TOP_SIGHTS, OfflineReadCache.KEY_VISIT_TIMELINE, OfflineReadCache.KEY_COLLECTIONS)) worldmarkRevision++
            }
            LocalWriteResult.QuotaExceeded, is LocalWriteResult.Failed -> failures[key] = result
        }
    }

    fun dismiss() {
        failures.clear()
        overviewUnconfirmed = false
        dateOnlyReceipt = dateOnlyReceipt.copy(status = DateOnlyReceiptStatus.None)
    }
}

internal val LocalOverviewReceiptScope = compositionLocalOf<kotlinx.coroutines.CoroutineScope?> { null }
internal val LocalOfflineCopyStatus = compositionLocalOf<OfflineCopyStatus?> { null }
internal val LocalAccountReadCache = compositionLocalOf<Pair<String, OfflineReadCache>?> { null }

@Composable
internal fun rememberOfflineReadCache(accountNamespace: String): OfflineReadCache {
    val shared = LocalAccountReadCache.current
    if (shared != null && shared.first == accountNamespace) return shared.second
    val status = LocalOfflineCopyStatus.current
    return remember(accountNamespace, status) {
        OfflineReadCache(namespace = accountNamespace, onSave = status?.let { it::record })
    }
}

/** Warnings take a row above the page. They stay until solved or dismissed. */
@Composable
internal fun OfflineCopyNotice(status: OfflineCopyStatus, modifier: Modifier = Modifier) {
    val messageKey = status.messageKey ?: return
    if (messageKey == UiText.OFFLINE_COPY_PENDING) return
    // Keep a stable owner separate from ErrorBanner's own message and dismiss semantics.
    Box(modifier.testTag("offline-copy-notice").semantics { liveRegion = LiveRegionMode.Polite }) {
        ErrorBanner(
            error = UserFacingError(LocalUiStrings.current.text(messageKey)),
            onDismiss = status::dismiss
        )
    }
}

/**
 * Saving comes and goes by itself soon after a page opens, so it floats over the page. In a row of its own it moved every
 * control down and up again, and a tap made at that moment missed. It takes no taps: they reach the page under it.
 */
@Composable
internal fun OfflineCopyPending(status: OfflineCopyStatus, modifier: Modifier = Modifier) {
    if (status.messageKey != UiText.OFFLINE_COPY_PENDING) return
    Box(
        modifier.testTag("offline-copy-notice").semantics { liveRegion = LiveRegionMode.Polite }
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        // Selectable text would take the tap.
        DisableSelection {
            Text(LocalUiStrings.current.text(UiText.OFFLINE_COPY_PENDING),
                modifier = Modifier.testTag("offline-copy-pending"),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
