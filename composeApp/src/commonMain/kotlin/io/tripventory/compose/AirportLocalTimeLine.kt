package io.tripventory.compose

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlin.time.Clock

@Composable
internal fun AirportLocalTimeLine(airportId: String, zoneId: String?, strings: UiStrings, detailed: Boolean = false) {
    val now by produceState(Clock.System.now(), airportId, zoneId) {
        while (true) {
            val current = Clock.System.now()
            value = current
            delay(60_000L - current.toEpochMilliseconds().mod(60_000L))
        }
    }
    val local = airportLocalTime(now, zoneId) ?: return
    if (detailed) {
        Text(
            strings.text(UiTextAviation.AIRPORT_LOCAL_TIME, local.time, local.utcOffset),
            modifier = Modifier.testTag("airport-local-time-details"),
            style = MaterialTheme.typography.bodyMedium,
        )
    } else {
        androidx.compose.foundation.layout.Column(Modifier.testTag("airport-local-time")) {
            Text(local.time, modifier = Modifier.testTag("airport-local-time-value"), style = MaterialTheme.typography.headlineSmall)
            Text(strings.text(UiTextAviation.AIRPORT_PASSPORT_CLOCK), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
