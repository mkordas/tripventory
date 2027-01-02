package io.tripventory.compose.explore

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.deals.*

internal fun durationLabel(minutes: Long) = buildList {
    if (minutes >= 60) add("${minutes / 60} h")
    if (minutes < 60 || minutes % 60 != 0L) add("${minutes % 60} min")
}.joinToString(" ")

@Composable
internal fun DealWindows(windows: List<OfferWindow>, selected: OfferWindow?, pick: (OfferWindow?) -> Unit) {
    if (windows.isEmpty()) return
    val strings = LocalUiStrings.current
    var open by remember { mutableStateOf(false) }
    if (selected != null) {
        TextButton({ pick(null) }, Modifier.testTag("deals-window-reset")) {
            Text(strings.text("sightach.undo") + " · " + strings.text("deals.time.windows"))
        }
        return
    }
    TextButton({ open = !open }, Modifier.testTag("deals-windows")) {
        Text(strings.text("deals.time.windows") + " · " + windows.size)
    }
    if (!open) return
    windows.forEachIndexed { i, window ->
        val best = window.best
        val fit = best.fit
        val zone = DealZone(fit.zoneId)
        OutlinedCard(onClick = { pick(window) }, modifier = Modifier.fillMaxWidth().testTag("deals-window-$i")) {
            Column(Modifier.padding(12.dp),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(strings.dateTime(zone.local(window.availableFrom).toString()) + " – " +
                    strings.dateTime(zone.local(window.gap.end).toString()) + " · " + zone.id,
                    style=MaterialTheme.typography.labelMedium)
                Text((best.deal.destinationCity ?: best.deal.destination) + " · " +
                    strings.text("deals.time.stay") + " " + durationLabel(best.stayMinutes),
                    style=MaterialTheme.typography.titleMedium)
                val work = fit.workMinutes
                if (fit.flexible) Text(strings.text("deals.time.flex"))
                if (fit.remoteMinutes > 0) Text(strings.text("deals.time.remote") + " · " + durationLabel(fit.remoteMinutes.toLong()))
                when {
                    work == null -> Text(strings.text("deals.time.unknown"))
                    work.isEmpty() && fit.remoteMinutes == 0 -> Text(strings.text("deals.time.none"))
                    work.size == 1 -> Text(strings.text("deals.time.one") + " · " +
                        strings.date(work.keys.single().toString()) + " · " + durationLabel(work.values.single().toLong()))
                    work.isNotEmpty() -> Text(strings.text("deals.time.leave") + " · " + work.size +
                        " · " + durationLabel(work.values.sum().toLong()))
                }
                if (fit.possibleFree) Text(strings.text("deals.time.maybe"))
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}
