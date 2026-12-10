package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** Labels owned by the Quick Capture sheet. Add Flight and Import reuse the flight strings from [UiTextAviation]. */
internal object UiTextQuickCapture {
    const val TITLE = "quick.title"
    const val ADD_TRIP = "quick.add_trip"
    const val CHECK_IN = "quick.check_in"
}

/**
 * The universal `+` action: one sheet with the four ways to record travel. Each action only navigates; the sheet keeps no state,
 * so nothing is written until the destination's own form is confirmed.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickCaptureSheet(
    onDismiss: () -> Unit,
    onAddFlight: () -> Unit,
    onAddTrip: () -> Unit,
    onCheckIn: () -> Unit,
    onImport: () -> Unit
) {
    val strings = LocalUiStrings.current
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("quick-capture-sheet")) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(strings.text(UiTextQuickCapture.TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            QuickCaptureAction(strings.text(UiTextAviation.FLIGHT_ADD), "quick-capture-add-flight", onAddFlight)
            QuickCaptureAction(strings.text(UiTextQuickCapture.ADD_TRIP), "quick-capture-add-trip", onAddTrip)
            QuickCaptureAction(strings.text(UiTextQuickCapture.CHECK_IN), "quick-capture-check-in", onCheckIn)
            QuickCaptureAction(strings.text(UiTextAviation.IMPORT_FLIGHTS), "quick-capture-import", onImport)
        }
    }
}

@Composable
private fun QuickCaptureAction(label: String, tag: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag)) { Text(label) }
}
