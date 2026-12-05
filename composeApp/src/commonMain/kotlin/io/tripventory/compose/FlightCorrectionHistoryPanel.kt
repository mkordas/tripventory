package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightCorrectionHistoryEntryDto
import kotlinx.coroutines.launch

@Composable
fun FlightCorrectionHistoryPanel(
    flightId: String,
    api: FlightApi,
    strings: UiStrings,
    refreshKey: Long
) {
    var expanded by remember(flightId) { mutableStateOf(false) }
    var loading by remember(flightId) { mutableStateOf(false) }
    var loaded by remember(flightId) { mutableStateOf(false) }
    var entries by remember(flightId) { mutableStateOf<List<FlightCorrectionHistoryEntryDto>>(emptyList()) }
    var error by remember(flightId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadHistory() {
        if (loading) return
        loading = true
        error = false
        scope.launch {
            runCatching { api.flightCorrectionHistory(flightId) }
                .onSuccess {
                    entries = it
                    loaded = true
                }
                .onFailure { error = true }
            loading = false
        }
    }

    LaunchedEffect(flightId, refreshKey) {
        if (expanded) {
            loaded = false
            loadHistory()
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        TextButton(
            onClick = {
                val opening = !expanded
                expanded = opening
                if (opening && !loaded && !loading) loadHistory()
            },
            modifier = Modifier.fillMaxWidth().testTag("flight-history-toggle-$flightId")
        ) {
            Text(strings.text(if (expanded) UiText.FLIGHT_HISTORY_CLOSE else UiText.FLIGHT_HISTORY_OPEN))
        }

        if (expanded) {
            Column(
                modifier = Modifier.fillMaxWidth().testTag("flight-history-$flightId"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    strings.text(UiText.FLIGHT_HISTORY_TITLE),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                if (loading) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text(strings.text(UiText.WORKING), style = MaterialTheme.typography.bodySmall)
                    }
                } else if (error) {
                    TextButton(onClick = ::loadHistory) {
                        Text(strings.text(UiText.FLIGHT_HISTORY_ERROR))
                    }
                } else if (entries.isEmpty()) {
                    Text(
                        strings.text(UiText.FLIGHT_HISTORY_EMPTY),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    entries.forEach { entry ->
                        FlightCorrectionHistoryEntryCard(entry, strings)
                    }
                }
            }
        }
    }
}

@Composable
private fun FlightCorrectionHistoryEntryCard(
    entry: FlightCorrectionHistoryEntryDto,
    strings: UiStrings
) {
    Card(
        modifier = Modifier.fillMaxWidth().testTag("flight-history-entry-${entry.id}"),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(entry.source.replace('_', ' '), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(entry.createdAt, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(entry.changedFields.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
            Text(strings.text(UiText.FLIGHT_HISTORY_BEFORE), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(formatAuditValues(entry.previousValues), style = MaterialTheme.typography.bodySmall)
            Text(strings.text(UiText.FLIGHT_HISTORY_AFTER), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
            Text(formatAuditValues(entry.newValues), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private fun formatAuditValues(values: Map<String, kotlinx.serialization.json.JsonElement>): String =
    values.entries.joinToString("\n") { (key, value) ->
        val label = Regex("([a-z])([A-Z])").replace(key) { match ->
            "${match.groupValues[1]} ${match.groupValues[2]}"
        }
        "$label: $value"
    }
