package io.tripventory.compose.timeline

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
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
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.OnThisDayEntryDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Top of the Life Logbook: prior-year events on today's month/day (device local date). Hidden when empty or when the read fails. */
@Composable
fun OnThisDaySection(api: LogbookApi) {
    val strings = LocalUiStrings.current
    val today = rememberToday().toString()
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf(OnThisDayState()) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(today) {
        try { state = OnThisDayState().withPage(api.onThisDay(today), append = false) }
        catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { state = OnThisDayState() } // a decoration, never an error banner
    }
    if (!state.visible) return

    Column(Modifier.fillMaxWidth().testTag("logbook-on-this-day"), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(strings.text(UiTextWorld.LOGBOOK_TODAY_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        state.shown.forEach { OnThisDayRow(it) }
        if (state.canExpand) {
            TextButton(onClick = { state = state.expand() }, modifier = Modifier.testTag("logbook-on-this-day-more")) { Text(strings.text(UiTextWorld.LOGBOOK_TODAY_MORE)) }
        }
        if (state.canLoadMore) {
            TextButton(
                enabled = !busy,
                onClick = {
                    val cursor = state.nextCursor ?: return@TextButton
                    busy = true
                    scope.launch {
                        runCatching { api.onThisDay(today, cursor) }.onSuccess { state = state.withPage(it, append = true) }
                        busy = false
                    }
                },
                modifier = Modifier.testTag("logbook-on-this-day-load-more")
            ) { Text(strings.text(UiTextWorld.LOGBOOK_LOAD_MORE)) }
        }
        if (state.expanded) {
            TextButton(onClick = { state = state.collapse() }) { Text(strings.text(UiTextWorld.LOGBOOK_TODAY_LESS)) }
        }
    }
}

@Composable
private fun OnThisDayRow(entry: OnThisDayEntryDto) {
    val strings = LocalUiStrings.current
    val kind = strings.text(when (entry.kind) { "FLIGHT" -> UiTextWorld.LOGBOOK_KIND_FLIGHT; "TRIP" -> UiTextWorld.LOGBOOK_KIND_TRIP; else -> UiTextWorld.LOGBOOK_KIND_VISIT })
    Card(Modifier.fillMaxWidth().testTag("logbook-on-this-day-entry")) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("$kind · ${entry.title}", fontWeight = FontWeight.SemiBold)
            Text(strings.text(yearsAgoKey(entry.yearsAgo), entry.yearsAgo) + " · " + entry.occurredOn, style = MaterialTheme.typography.bodySmall)
            entry.echoes.firstOrNull()?.let { echo ->
                Text(
                    strings.text(UiTextWorld.LOGBOOK_TODAY_ECHO, echo.title, strings.text(yearsAgoKey(echo.yearsAgo), echo.yearsAgo)),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.testTag("logbook-on-this-day-echo")
                )
            }
        }
    }
}
