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
internal fun AirportLocalTimeLine(airportId: String, zoneId: String?, strings: UiStrings) {
    val now by produceState(Clock.System.now(), airportId, zoneId) {
        while (true) {
            val current = Clock.System.now()
            value = current
            delay(60_000L - current.toEpochMilliseconds().mod(60_000L))
        }
    }
    val local = airportLocalTime(now, zoneId) ?: return
    Text(
        strings.text(UiTextAviation.AIRPORT_LOCAL_TIME, local.time, local.utcOffset),
        modifier = Modifier.testTag("airport-local-time"),
        style = MaterialTheme.typography.bodyMedium
    )
}
