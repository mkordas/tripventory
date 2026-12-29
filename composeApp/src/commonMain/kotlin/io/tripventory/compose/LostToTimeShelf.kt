package io.tripventory.compose

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.LostToTimeContactDto
import io.tripventory.shared.api.LostToTimeShelfDto

// Keep the read and explicit retry in the route. LazyColumn can dispose the explorer
// while earlier tools finish loading, even without the user scrolling.
internal class LostToTimeShelfState {
    var shelf by mutableStateOf<LostToTimeShelfDto?>(null)
    var loadFailed by mutableStateOf(false)
    var attempt by mutableStateOf(0)
}

@Composable
internal fun rememberLostToTimeShelf(api: AirportDirectoryApi, accountNamespace: String): LostToTimeShelfState {
    val state = remember(api, accountNamespace) { LostToTimeShelfState() }
    val attempt = state.attempt
    LaunchedEffect(state, attempt) {
        if (attempt == 0) return@LaunchedEffect
        cancellableRunCatching { api.lostToTime() }
            .onSuccess { state.shelf = it }
            .onFailure { state.loadFailed = true }
    }
    return state
}

/**
 * TV-347: the private "Lost to Time" shelf in Flights. It lists the user's own flown endpoints at airports that have since
 * closed, dated before the closure; each row opens its flight. A confirmed empty result is hidden; an unread shelf offers retry.
 * Adds no tier, points or aircraft claim.
 */
@Composable
internal fun LostToTimeShelf(state: LostToTimeShelfState, onOpenFlight: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    val focusManager = LocalFocusManager.current
    // Do not fetch until the explorer first enters composition.
    LaunchedEffect(state) { if (state.attempt == 0) state.attempt++ }
    val current = state.shelf?.takeIf { it.items.isNotEmpty() }
    if (current == null && !state.loadFailed) return
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth().testTag("lost-to-time")
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.text(UiTextAviation.AIRPORT_LOST_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(strings.text(UiTextAviation.AIRPORT_LOST_INTRO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.loadFailed) {
                Text(
                    strings.text(UiText.GENERIC_ERROR),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("lost-to-time-error").semantics { liveRegion = LiveRegionMode.Polite },
                )
                OutlinedButton(
                    onClick = {
                        focusManager.clearFocus()
                        state.loadFailed = false
                        state.attempt++
                    },
                    modifier = Modifier.testTag("lost-to-time-retry"),
                ) { Text(strings.text(UiText.STATE_RETRY)) }
            } else if (current != null) {
                current.items.forEach { LostToTimeRow(it, onOpenFlight) }
                if (current.remaining > 0) {
                    Text(strings.text(UiTextAviation.AIRPORT_LOST_MORE, current.remaining), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun LostToTimeRow(item: LostToTimeContactDto, onOpenFlight: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    val key = if (item.contact == "ARRIVAL") UiTextAviation.AIRPORT_LOST_LANDED else UiTextAviation.AIRPORT_LOST_DEPARTED
    val headline = strings.text(key, listOfNotNull(item.iataCode, item.airportName).joinToString(" · "))
    val detail = listOfNotNull(item.localDate, item.flightNumber, strings.text(UiTextAviation.AIRPORT_LOST_CLOSED, item.closedOn)).joinToString(" · ")
    val open = onOpenFlight?.let { { it(item.flightId) } }
    val rowTag = "lost-to-time-${item.flightId}-${item.contact}"
    val rowShape = RoundedCornerShape(12.dp)
    var focused by remember(rowTag) { mutableStateOf(false) }
    val showFocus = open != null && focused
    val tap = if (open != null) {
        Modifier.clip(rowShape)
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Enter) return@onPreviewKeyEvent false
                // Keep one activation per press and do not also dispatch clickable's key handling.
                if (event.type == KeyEventType.KeyUp) open()
                true
            }
            .clickable(onClick = open)
    } else Modifier
    val focusIndicator = if (showFocus) {
        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, rowShape).testTag("$rowTag-focus-ready")
    } else Modifier
    Box(Modifier.fillMaxWidth().then(focusIndicator)) {
        Row(
            Modifier.fillMaxWidth().then(tap).heightIn(min = 56.dp).padding(vertical = 4.dp)
                .semantics(mergeDescendants = true) { contentDescription = "$headline, $detail"; if (open != null) role = Role.Button }
                .testTag(rowTag),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (open != null) Text(strings.text(UiTextAviation.AIRPORT_LOST_OPEN), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
        }
    }
}
