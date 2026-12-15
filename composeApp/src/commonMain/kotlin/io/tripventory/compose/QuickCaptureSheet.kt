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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.AppRoute

/** Labels owned by the Quick Capture sheet. Add Flight and Import reuse the flight strings from [UiTextAviation]. */
internal object UiTextQuickCapture {
    const val TITLE = "quick.title"
    const val ADD_TRIP = "quick.add_trip"
    const val CHECK_IN = "quick.check_in"
}

/** Ephemeral capture intents; URLs remain the canonical existing routes. */
internal enum class QuickCaptureTarget(val route: AppRoute) {
    FLIGHT(AppRoute.Flights), TRIP(AppRoute.RoadTrips), CHECK_IN(AppRoute.Explore()), IMPORT(AppRoute.FlightImport)
}

/** The universal `+` action opens the existing editor directly; selection itself never writes travel facts. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickCaptureSheet(
    onDismiss: () -> Unit,
    onAddFlight: () -> Unit,
    onAddTrip: () -> Unit,
    onCheckIn: () -> Unit,
    onImport: () -> Unit,
    api: FlightApi? = null,
    onPasted: () -> Unit = {}
) {
    val strings = LocalUiStrings.current
    var pasteAvailable by remember(api) { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(api) { pasteAvailable = api != null && runCatching { api.travelParserAvailable() }.getOrDefault(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, modifier = Modifier.testTag("quick-capture-sheet")) {
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(strings.text(UiTextQuickCapture.TITLE), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (pasting && api != null) {
                io.tripventory.compose.imports.PasteTravelTextCard(
                    api = api, strings = strings, onAdded = onPasted,
                    onMessage = { message = it }, onError = { message = it }
                )
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                return@Column
            }
            QuickCaptureAction(strings.text(UiTextAviation.FLIGHT_ADD), "quick-capture-add-flight", onAddFlight)
            QuickCaptureAction(strings.text(UiTextQuickCapture.ADD_TRIP), "quick-capture-add-trip", onAddTrip)
            QuickCaptureAction(strings.text(UiTextQuickCapture.CHECK_IN), "quick-capture-check-in", onCheckIn)
            QuickCaptureAction(strings.text(UiTextAviation.IMPORT_FLIGHTS), "quick-capture-import", onImport)
            if (pasteAvailable) QuickCaptureAction(strings.text(UiTextDiscovery.PASTE_TITLE), "quick-capture-paste-text") { pasting = true }
        }
    }
}

@Composable
private fun QuickCaptureAction(label: String, tag: String, onClick: () -> Unit) {
    val focus = LocalFocusManager.current
    OutlinedButton(onClick = { focus.clearFocus(force = true); onClick() }, modifier = Modifier.fillMaxWidth().testTag(tag)) { Text(label) }
}
