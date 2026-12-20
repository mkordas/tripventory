package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Column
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
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.MapLinks
import io.tripventory.compose.UiTextEntity
import io.tripventory.compose.platformCopyTextConfirmed
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch

internal fun canCopyCatalogueCoordinate(entityType: String, lifecycleStatus: String?): Boolean =
    entityType == "ATTRACTION" && lifecycleStatus == "ACTIVE"

internal fun catalogueCoordinateText(latitude: Double, longitude: Double): String? {
    if (latitude !in -90.0..90.0 || longitude !in -180.0..180.0) return null
    return "${MapLinks.coordinate(latitude)}, ${MapLinks.coordinate(longitude)}"
}

@Composable
internal fun PlaceCoordinateCopy(entityId: String, latitude: Double, longitude: Double) {
    val value = catalogueCoordinateText(latitude, longitude) ?: return
    val strings = LocalUiStrings.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var writing by remember(entityId, value) { mutableStateOf(false) }
    var copied by remember(entityId, value) { mutableStateOf<Boolean?>(null) }

    Column {
        TextButton(
            enabled = !writing,
            modifier = Modifier.testTag("entity-coordinate-copy"),
            onClick = {
                if (!writing) {
                    writing = true
                    copied = null
                    // Browser clipboard writes need the original button activation.
                    scope.launch(start = CoroutineStart.UNDISPATCHED) {
                        try {
                            copied = platformCopyTextConfirmed(value)
                                ?: runCatching { clipboard.setText(AnnotatedString(value)); true }.getOrDefault(false)
                        } finally {
                            writing = false
                        }
                    }
                }
            },
        ) { Text(strings.text(UiTextEntity.COORDINATE_COPY)) }
        copied?.let { ok ->
            Text(
                strings.text(if (ok) UiTextEntity.COORDINATE_COPIED else UiTextEntity.COORDINATE_COPY_FAILED),
                style = MaterialTheme.typography.bodySmall,
                color = if (ok) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("entity-coordinate-copy-result")
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}
