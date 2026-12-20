package io.tripventory.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

/** Copies the visible date label only; no trip identity or content enters the clipboard. */
@Composable
internal fun TripDateCopyAction(tripId: String, dateLabel: String, strings: UiStrings) {
    val scope = rememberCoroutineScope()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    var result by remember(tripId, dateLabel) { mutableStateOf<Boolean?>(null) }
    var busy by remember(tripId, dateLabel) { mutableStateOf(false) }
    TextButton(onClick = {
        if (!busy) {
            busy = true
            result = null
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    // A browser refusal is a result, not a reason to report success from a fallback.
                    result = platformCopyTextConfirmed(dateLabel)
                        ?: runCatching { clipboard.setText(AnnotatedString(dateLabel)); true }.getOrDefault(false)
                } finally {
                    busy = false
                }
            }
        }
    }, enabled = !busy, modifier = Modifier.testTag("trip-copy-dates")) {
        Text(strings.text("road.copy_dates"))
    }
    result?.let { copied ->
        Text(
            strings.text(if (copied) "road.dates_copied" else "road.dates_copy_failed"),
            color = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.testTag("trip-copy-dates-result").semantics { liveRegion = LiveRegionMode.Polite }
        )
    }
}
