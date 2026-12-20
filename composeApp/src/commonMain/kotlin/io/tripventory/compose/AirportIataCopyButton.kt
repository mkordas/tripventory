package io.tripventory.compose

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

@Composable
internal fun AirportIataCopyButton(code: String, modifier: Modifier) {
    val strings = LocalUiStrings.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember(code) { mutableStateOf<Boolean?>(null) }
    var busy by remember(code) { mutableStateOf(false) }
    OutlinedButton(
        modifier = modifier.testTag("airport-copy-iata"),
        enabled = !busy,
        onClick = {
            if (!busy) {
                busy = true
                // Start browser clipboard access inside the originating click.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        copied = platformCopyTextConfirmed(code)
                            ?: runCatching { clipboard.setText(AnnotatedString(code)); true }.getOrDefault(false)
                    } finally {
                        busy = false
                    }
                }
            }
        }
    ) {
        Text(strings.text(when (copied) {
            true -> UiTextAviation.AIRPORT_IATA_COPIED
            false -> UiTextAviation.AIRPORT_IATA_COPY_FAILED
            null -> UiTextAviation.AIRPORT_COPY_IATA
        }))
    }
}
