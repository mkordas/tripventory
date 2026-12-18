package io.tripventory.compose

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.LostToTimeContactDto
import io.tripventory.shared.api.LostToTimeShelfDto

/**
 * TV-347: the private "Lost to Time" shelf in Flights. It lists the user's own flown endpoints at airports that have since
 * closed, dated before the closure; each row opens its flight. Hidden while empty or when the server cannot answer, so it never
 * claims history it could not read. Adds no tier, points or aircraft claim.
 */
@Composable
internal fun LostToTimeShelf(api: AirportDirectoryApi, accountNamespace: String, onOpenFlight: ((String) -> Unit)?) {
    val strings = LocalUiStrings.current
    var shelf by remember(accountNamespace) { mutableStateOf<LostToTimeShelfDto?>(null) }
    // Stale-response guard: cancelled with the effect on an account or client change, so only the current account's shelf is ever shown.
    LaunchedEffect(api, accountNamespace) {
        shelf = null
        shelf = runCatching { api.lostToTime() }.getOrNull()
    }
    val current = shelf?.takeIf { it.items.isNotEmpty() } ?: return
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
            current.items.forEach { LostToTimeRow(it, onOpenFlight) }
            if (current.remaining > 0) {
                Text(strings.text(UiTextAviation.AIRPORT_LOST_MORE, current.remaining), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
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
    var focused by remember(item.flightId, item.contact) { mutableStateOf(false) }
    val rowTag = "lost-to-time-${item.flightId}-${item.contact}"
    val tap = if (open != null) {
        Modifier.clip(RoundedCornerShape(12.dp))
            .onFocusChanged { focused = it.isFocused }
            .onPreviewKeyEvent { event ->
                if (event.key != Key.Enter) return@onPreviewKeyEvent false
                // Keep one activation per press and do not also dispatch clickable's key handling.
                if (event.type == KeyEventType.KeyUp) open()
                true
            }
            .clickable(onClick = open)
    } else Modifier
    Row(
        Modifier.fillMaxWidth().then(tap).heightIn(min = 56.dp).padding(vertical = 4.dp)
            .semantics(mergeDescendants = true) { contentDescription = "$headline, $detail"; if (open != null) role = Role.Button }
            .testTag(if (focused) "$rowTag-focused" else rowTag),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(headline, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open != null) Text(strings.text(UiTextAviation.AIRPORT_LOST_OPEN), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    }
}
