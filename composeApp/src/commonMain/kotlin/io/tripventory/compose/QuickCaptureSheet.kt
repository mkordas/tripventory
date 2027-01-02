package io.tripventory.compose

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.shared.domain.AppRoute
import kotlinx.coroutines.launch

internal object UiTextQuickCapture {
    const val TITLE = "quick.title"
    const val ACTION = "quick.action"
    const val ADD_TRIP = "quick.add_trip"
    const val CHECK_IN = "quick.check_in"
    const val IMPORT_FLIGHTS = "quick.import_flights"
    const val STORY_TITLE = "quick.story_title"
    const val STORY_HINT = "quick.story_hint"
    const val STORY_INPUT = "quick.story_input"
    const val STORY_VOICE = "quick.story_voice"
    const val MANUAL = "quick.manual"
    const val BACK = "quick.back"
    const val CHOOSE_MODE = "quick.choose_mode"
    const val FINISH_TRIP = "quick.finish_trip"
}

internal enum class QuickCaptureTarget(val route: AppRoute) {
    FLIGHT(AppRoute.Flights), TRIP(AppRoute.RoadTrips), CHECK_IN(AppRoute.Explore("visits")), IMPORT(AppRoute.FlightImport)
}

/** The existing editors retain ownership of all save and validation rules. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuickCaptureSheet(
    onDismiss: () -> Unit,
    onAddFlight: () -> Unit,
    onAddTrip: () -> Unit,
    onCheckIn: () -> Unit,
    onImport: () -> Unit,
    api: FlightApi? = null,
    onPasted: () -> Unit = {},
    onOpenTravelStory: ((draftId: String?) -> Unit)? = null,
    activeDraftId: String? = null
) {
    val strings = LocalUiStrings.current
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var pasteAvailable by remember(api) { mutableStateOf(false) }
    var pasting by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val voiceSupported = remember { platformVoiceInputSupported() }
    LaunchedEffect(api) { pasteAvailable = api != null && runCatching { api.travelParserAvailable() }.getOrDefault(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, modifier = Modifier.testTag("quick-capture-sheet")) {
        val focus = LocalFocusManager.current
        fun leave(action: () -> Unit) {
            if (closing) return
            closing = true
            focus.clearFocus(force = true)
            scope.launch {
                sheetState.hide()
                if (!sheetState.isVisible) action() else closing = false
            }
        }
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (pasting) {
                    IconButton(onClick = { focus.clearFocus(force = true); pasting = false; message = null }, modifier = Modifier.testTag("quick-capture-back")) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = strings.text(UiTextQuickCapture.BACK))
                    }
                }
                Text(strings.text(UiTextQuickCapture.TITLE), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                // Keep the actual named Close control 48dp, not only an expanded
                // Material minimum-touch region around a smaller semantic node.
                Box(
                    modifier = Modifier.size(48.dp).clip(CircleShape)
                        .clickable(enabled = !closing, role = Role.Button, onClick = { leave(onDismiss) })
                        .testTag("quick-capture-close"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Close,
                        contentDescription = strings.text(UiText.COMMON_CANCEL),
                        tint = if (closing) LocalContentColor.current.copy(alpha = 0.38f) else LocalContentColor.current,
                    )
                }
            }
            if (pasting && api != null) {
                io.tripventory.compose.imports.PasteTravelTextCard(
                    api = api, strings = strings, onAdded = onPasted,
                    onMessage = { message = it }, onError = { message = it },
                    storyMode = true, availabilityKnown = true
                )
                message?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurface) }
                return@Column
            }
            if (onOpenTravelStory != null) {
                QuickCaptureAction(
                    label = if (activeDraftId != null) strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_RESUME_DRAFT)
                    else strings.text(io.tripventory.compose.story.UiTextStory.ENTRY_EXTEND),
                    tag = "quick-capture-travel-story",
                    icon = QuickCaptureIcons.Sparkles,
                    enabled = !closing
                ) { leave { onOpenTravelStory(activeDraftId) } }
            }
            if (pasteAvailable) {
                Surface(
                    onClick = { focus.clearFocus(force = true); pasting = true },
                    enabled = !closing,
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    modifier = Modifier.fillMaxWidth().testTag("quick-capture-paste-text")
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(QuickCaptureIcons.Sparkles, contentDescription = null, modifier = Modifier.size(24.dp))
                            Text(strings.text(UiTextQuickCapture.STORY_TITLE), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            Icon(Icons.Filled.ArrowForward, contentDescription = null, modifier = Modifier.size(20.dp))
                        }
                        Text(strings.text(UiTextQuickCapture.STORY_HINT), style = MaterialTheme.typography.bodyMedium)
                        if (voiceSupported) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(QuickCaptureIcons.Mic, contentDescription = null, modifier = Modifier.size(16.dp))
                            Text(strings.text(UiTextQuickCapture.STORY_VOICE), style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                Text(strings.text(UiTextQuickCapture.MANUAL), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
            QuickCaptureAction(strings.text(UiTextAviation.FLIGHT_ADD), "quick-capture-add-flight", TripventoryIcons.Flight, !closing) { leave(onAddFlight) }
            QuickCaptureAction(strings.text(UiTextQuickCapture.ADD_TRIP), "quick-capture-add-trip", TripventoryIcons.Route, !closing) { leave(onAddTrip) }
            QuickCaptureAction(strings.text(UiTextQuickCapture.CHECK_IN), "quick-capture-check-in", StatIcons.Place, !closing) { leave(onCheckIn) }
            HorizontalDivider()
            QuickCaptureAction(strings.text(UiTextQuickCapture.IMPORT_FLIGHTS), "quick-capture-import", QuickCaptureIcons.FileUpload, !closing) { leave(onImport) }
        }
    }
}

@Composable
private fun QuickCaptureAction(label: String, tag: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Surface(onClick = onClick, enabled = enabled, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
                Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                    Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(22.dp))
                }
            }
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.ArrowForward, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
    }
}

/** Keep the 40dp circle aligned with Settings and the full 48dp target tappable. */
@Composable
internal fun OverviewQuickCaptureAction(strings: UiStrings, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("global-quick-capture")
            .padding(4.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Icon(Icons.Filled.Add, contentDescription = strings.text(UiTextQuickCapture.TITLE),
            tint = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}
