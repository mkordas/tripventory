package io.tripventory.compose.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.font.FontWeight
import io.tripventory.compose.StatIcons
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.HOLD_TO_COPY_HINT
import io.tripventory.compose.HoldCopyFeedback
import io.tripventory.compose.HoldToCopyCode
import io.tripventory.compose.LocalOffline
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText

/** What an error banner shows: a user-facing message and, when the server issued one, the support code. */
data class UserFacingError(val message: String, val supportCode: String? = null)

/**
 * The banner content for any failure (TV-281): the API's localized message and its `requestId` support code,
 * otherwise [fallback]. Exception text that did not come from the API envelope (transport errors, stack details)
 * is never shown.
 */
fun userFacingError(error: Throwable, fallback: String): UserFacingError {
    val api = error as? ApiCallException ?: return UserFacingError(fallback)
    return UserFacingError(api.message.ifBlank { fallback }, api.requestId?.takeIf(String::isNotBlank))
}

/** Error card with the message, a press-and-hold copyable support code; [onDismiss] adds a dismiss button. */
@Composable
fun ErrorBanner(error: UserFacingError, modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) =
    ErrorBanner(error, modifier, quiet = LocalOffline.current, onDismiss = onDismiss)

/** The quiet variant is opt-in; a grouped recovery action keeps the full row for the support code. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ErrorBanner(
    error: UserFacingError,
    modifier: Modifier = Modifier,
    quiet: Boolean,
    onRetry: (() -> Unit)? = null,
    heading: String? = null,
    retryLabel: String? = null,
    recoveryAction: (@Composable () -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val foreground = if (quiet) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer
    Card(
        modifier = modifier.fillMaxWidth().testTag("error-banner"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (quiet) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.fillMaxWidth().padding(if (heading == null) 12.dp else 24.dp),
            verticalArrangement = Arrangement.spacedBy(if (heading == null) 4.dp else 12.dp)) {
            if (heading != null) {
                Icon(StatIcons.Public, contentDescription = null, tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.align(Alignment.CenterHorizontally).size(40.dp))
                Text(heading, modifier = Modifier.fillMaxWidth().testTag("error-banner-title"),
                    style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Text(
                    error.message,
                    modifier = Modifier.weight(1f).testTag("error-banner-message"),
                    color = foreground,
                    textAlign = if (heading == null) TextAlign.Start else TextAlign.Center
                )
                onDismiss?.let { TextButton(onClick = it) { Text(strings.text(UiText.DISMISS)) } }
            }
            error.supportCode?.let { code ->
                HoldToCopyCode(code, strings.text(UiText.COPY_SUPPORT_CODE), "error-banner-support-code") { action, result ->
                    // Text selection in the parent must not consume this touch hold.
                    DisableSelection {
                        Text(
                            strings.text(UiText.SUPPORT_CODE, code),
                            style = MaterialTheme.typography.labelMedium,
                            color = foreground,
                            modifier = action.heightIn(min = 44.dp).wrapContentHeight(),
                        )
                    }
                    if (recoveryAction != null) {
                        FlowRow(
                            modifier = Modifier.fillMaxWidth().testTag("error-banner-actions"),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) { recoveryAction() }
                    }
                    result?.let { copied ->
                        Text(
                            strings.text(when (copied) {
                                HoldCopyFeedback.HoldHint -> HOLD_TO_COPY_HINT
                                HoldCopyFeedback.Copied -> UiText.SUPPORT_CODE_COPIED
                                HoldCopyFeedback.Failed -> UiText.COPY_SUPPORT_CODE_FAILED
                            }),
                            modifier = Modifier.testTag("error-banner-copy-status").semantics { liveRegion = LiveRegionMode.Polite },
                            color = foreground,
                            style = MaterialTheme.typography.labelMedium,
                        )
                    }
                }
            }
            onRetry?.let { retry ->
                val action = { focus.clearFocus(force = true); retry() }
                val label = retryLabel ?: strings.text(UiText.STATE_RETRY)
                if (heading != null) {
                    Button(onClick = action, modifier = Modifier.fillMaxWidth().testTag("error-banner-retry")) { Text(label) }
                } else {
                    TextButton(onClick = action, modifier = Modifier.align(Alignment.End).testTag("error-banner-retry")) { Text(label) }
                }
            }
        }
    }
}
