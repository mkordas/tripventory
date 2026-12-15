package io.tripventory.compose.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import io.tripventory.compose.ApiCallException
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.compose.platformCopyText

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

/** Error card with the message, the support code and a "Copy code" action; [onDismiss] adds a dismiss button. */
@Composable
fun ErrorBanner(error: UserFacingError, modifier: Modifier = Modifier, onDismiss: (() -> Unit)? = null) =
    ErrorBanner(error, modifier, quiet = false, onDismiss = onDismiss)

/** The quiet variant is opt-in; preserve the existing trailing-lambda dismiss contract. */
@Composable
internal fun ErrorBanner(
    error: UserFacingError,
    modifier: Modifier = Modifier,
    quiet: Boolean,
    onRetry: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    val foreground = if (quiet) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onErrorContainer
    @Suppress("DEPRECATION")
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    var copied by remember(error) { mutableStateOf(false) }
    Card(
        modifier = modifier.fillMaxWidth().testTag("error-banner"),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = if (quiet) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.errorContainer)
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Text(
                    error.message,
                    modifier = Modifier.weight(1f).testTag("error-banner-message"),
                    color = foreground
                )
                onDismiss?.let { TextButton(onClick = it) { Text(strings.text(UiText.DISMISS)) } }
            }
            error.supportCode?.let { code ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        strings.text(UiText.SUPPORT_CODE, code),
                        style = MaterialTheme.typography.labelMedium,
                        color = foreground,
                        modifier = Modifier.weight(1f, fill = false).testTag("error-banner-support-code")
                    )
                    TextButton(
                        onClick = {
                            copied = platformCopyText(code) ||
                                runCatching { clipboard.setText(AnnotatedString(code)); true }.getOrDefault(false)
                        },
                        modifier = Modifier.testTag("error-banner-copy")
                    ) { Text(strings.text(if (copied) UiText.SUPPORT_CODE_COPIED else UiText.COPY_SUPPORT_CODE)) }
                }
            }
            onRetry?.let { retry ->
                TextButton(
                    onClick = { focus.clearFocus(force = true); retry() },
                    modifier = Modifier.align(Alignment.End).testTag("error-banner-retry")
                ) { Text(strings.text(UiText.STATE_RETRY)) }
            }
        }
    }
}
