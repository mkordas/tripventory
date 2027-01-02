package io.tripventory.compose.common

import androidx.compose.runtime.collectAsState
import io.tripventory.compose.OfflineMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalOffline
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText

/** The single state a data-backed screen region shows. */
enum class ScreenStateKind { LOADING, ERROR, OFFLINE, UNKNOWN, EMPTY, CONTENT }

/**
 * Chooses the state for a region from its inputs (TV-391).
 *
 * - A known positive [count] is always [ScreenStateKind.CONTENT]; any stale/offline notice is layered on top by the caller.
 * - While [loading], a zero or unknown count is never shown as empty.
 * - After a failure ([error]), a zero or unknown count is never shown as empty.
 * - Offline with no positive count is [ScreenStateKind.OFFLINE], because a zero from the local copy is not a fact.
 * - A null [count] that was not loaded, failed or offline is [ScreenStateKind.UNKNOWN]: it is never rendered as zero.
 * - Only a known zero, online, with no failure is [ScreenStateKind.EMPTY].
 */
fun resolveScreenState(
    count: Int?,
    loading: Boolean = false,
    error: UserFacingError? = null,
    offline: Boolean = false,
): ScreenStateKind = when {
    count != null && count > 0 -> ScreenStateKind.CONTENT
    loading -> ScreenStateKind.LOADING
    error != null -> ScreenStateKind.ERROR
    offline -> ScreenStateKind.OFFLINE
    count == 0 -> ScreenStateKind.EMPTY
    else -> ScreenStateKind.UNKNOWN
}

/** Loading indicator with an announced label. [tag] lets two regions on one screen be told apart. */
@Composable
fun LoadingState(modifier: Modifier = Modifier, tag: String = "screen-state-loading") {
    val strings = LocalUiStrings.current
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp).testTag(tag)
            .semantics { liveRegion = LiveRegionMode.Polite },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CircularProgressIndicator()
        Text(strings.text(UiText.STATE_LOADING), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Empty state. [unknown] = true says the value has not been counted yet, so the screen does not claim zero.
 */
@Composable
fun EmptyState(
    modifier: Modifier = Modifier,
    unknown: Boolean = false,
    message: String? = null,
    centered: Boolean = false,
) {
    val strings = LocalUiStrings.current
    Text(
        message ?: strings.text(if (unknown) UiText.STATE_UNKNOWN else UiText.STATE_EMPTY),
        style = if (centered) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
        textAlign = if (centered) androidx.compose.ui.text.style.TextAlign.Center else null,
        modifier = modifier
            .fillMaxWidth()
            .padding(if (centered) 4.dp else 16.dp)
            .testTag(if (unknown) "screen-state-unknown" else "screen-state-empty"),
    )
}

internal data class RetryPresentation(val error: UserFacingError, val quiet: Boolean)

/** Infer nothing about a write from its generic error text. Only the caller knows the operation. */
internal fun retryPresentation(
    error: UserFacingError, quiet: Boolean, offline: Boolean, recoverableRead: Boolean,
    generic: String, offlineCopy: String,
): RetryPresentation {
    val missingOfflineRead = offline && recoverableRead && error.supportCode == null &&
        error.message.endsWith(generic)
    val shown = if (missingOfflineRead) UserFacingError(error.message.removeSuffix(generic) + offlineCopy) else error
    return RetryPresentation(shown, quiet || missingOfflineRead)
}

/**
 * Failure with a retry action. The retry button takes focus when it appears so keyboard and screen-reader users land on the recovery action.
 */
@Composable
fun RetryState(
    error: UserFacingError,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    tag: String = "screen-state-retry",
    actionTag: String = "screen-state-retry-action",
    // Only opt into quiet for a recoverable read/preview; uncertain writes retain error emphasis.
    quiet: Boolean = false,
    recoverableRead: Boolean = false,
) {
    val strings = LocalUiStrings.current
    val (shown, calm) = retryPresentation(error, quiet, LocalOffline.current, recoverableRead,
        strings.text(UiText.GENERIC_ERROR), strings.text(UiText.STATE_NO_COPY))
    val retryFocus = remember(error) { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Offline the card is expected, and focusing it would scroll the page away from what was opened.
    val offline = OfflineMode.disconnected.collectAsState().value
    LaunchedEffect(error) { if (!offline) runCatching { retryFocus.requestFocus() } }
    val retryAction: @Composable () -> Unit = {
        // Release focus before the state changes, so the removed button does not drop focus to the root.
        Button(onClick = { focusManager.clearFocus(force = true); onRetry() }, modifier = Modifier.focusRequester(retryFocus).testTag(actionTag)) {
            Text(strings.text(UiText.STATE_RETRY))
        }
    }
    val grouped = shown.supportCode != null
    val insets = if (grouped) Modifier else Modifier.padding(16.dp)
    Column(modifier = modifier.fillMaxWidth().then(insets).testTag(tag), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (grouped) {
            ErrorBanner(shown, quiet = calm, recoveryAction = retryAction)
        } else {
            ErrorBanner(error = shown, quiet = calm)
            retryAction()
        }
    }
}

/**
 * Notice shown above saved data when the device is offline or the data is older than the current view.
 * [lastUpdated] is an already formatted date; when null the offline notice is shown without a date.
 */
@Composable
fun OfflineOrStaleNotice(offline: Boolean, lastUpdated: String?, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    // The app-wide banner already says the device is offline; a section only adds what it alone knows.
    val sayOffline = offline && !LocalOffline.current
    val stale = lastUpdated?.let { strings.text(UiText.STATE_STALE, strings.date(it)) }
    val message = when {
        stale != null && sayOffline -> strings.text(UiText.STATE_OFFLINE) + " · " + stale
        stale != null -> stale
        sayOffline -> strings.text(UiText.STATE_OFFLINE)
        else -> return
    }
    ScreenStateNotice(message, modifier)
}

/** A non-blocking, announced notice; stale or partial data need not mean the device is offline. */
@Composable
fun ScreenStateNotice(
    message: String,
    modifier: Modifier = Modifier,
    tag: String = "screen-state-notice",
) {
    Text(
        message,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier.fillMaxWidth().testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
    )
}
