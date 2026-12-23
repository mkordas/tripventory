package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.shared.api.FlightCountryImpactDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.api.ManualFlightRequestDto
import io.tripventory.shared.common.bestEffort
import io.tripventory.shared.domain.formatDuration
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Before a flight is saved: which countries it would add and which it would stop counting (a flight can shorten a stay below
 * the transit limit). A loss is always spelled out with its cause, and the user can keep counting the country at once;
 * nothing changes silently. Without a connection the preview is skipped and the flight can still be saved.
 */
@Composable
internal fun FlightCountryImpactCard(flight: ManualFlightDto, api: FlightApi, strings: UiStrings) {
    val scope = rememberCoroutineScope()
    var refresh by remember(flight) { mutableStateOf(0) }
    var impact by remember(flight) { mutableStateOf<FlightCountryImpactDto?>(null) }
    var checked by remember(flight) { mutableStateOf(false) }
    LaunchedEffect(flight, refresh) {
        delay(350) // wait for the user to stop typing
        impact = runCatching { api.flightCountryImpact(ManualFlightRequestDto(randomRequestId(), flight)) }.getOrNull()
        checked = true
    }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
        modifier = Modifier.fillMaxWidth().testTag("flight-impact")
    ) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(strings.text(UiTextAviation.IMPACT_TITLE), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val result = impact
            when {
                !checked -> Text(strings.text(UiTextAviation.IMPACT_CHECKING), style = MaterialTheme.typography.bodySmall)
                result == null -> Text(strings.text(UiTextAviation.IMPACT_UNAVAILABLE), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("flight-impact-unavailable"))
                result.problem != null -> Text(result.problem!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("flight-impact-problem"))
                else -> {
                    val limit = formatDuration(result.transitThresholdMinutes.toLong())
                    if (result.gained.isEmpty() && result.lost.isEmpty()) {
                        Text(strings.text(UiTextAviation.IMPACT_NONE), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("flight-impact-none"))
                    }
                    result.gained.forEach { country ->
                        Text(strings.text(UiTextAviation.IMPACT_GAIN, country.name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.testTag("flight-impact-gain"))
                    }
                    result.lost.forEach { country ->
                        Text(strings.text(UiTextAviation.IMPACT_LOSE, country.name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("flight-impact-lose"))
                        country.causes.forEach { cause ->
                            // A date-only landing has no stay length, so there is nothing honest to quote.
                            if (cause.stayMinutes != null) Text(
                                strings.text(UiTextAviation.IMPACT_LOSE_CAUSE, cause.flightNumber, "${cause.originIata.orEmpty()} → ${cause.destinationIata.orEmpty()}", formatDuration(cause.stayMinutes ?: 0), limit),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        OutlinedButton(onClick = {
                            scope.launch {
                                country.causes.forEach { bestEffort { api.setFlightStayOverride(it.flightId, "COUNT") } }
                                refresh++
                            }
                        }, modifier = Modifier.testTag("flight-impact-keep")) { Text(strings.text(UiTextAviation.IMPACT_KEEP, country.name)) }
                    }
                    if (result.newFlightCounted == false) {
                        Text(
                            when (flight.timePrecision) {
                                "DATE_ONLY" -> strings.text(UiTextAviation.IMPACT_THIS_TRANSIT_DATE_ONLY, result.newFlightCountryName.orEmpty())
                                "MONTH", "YEAR" -> strings.text(UiTextAviation.IMPACT_THIS_COARSE, result.newFlightCountryName.orEmpty())
                                else -> strings.text(UiTextAviation.IMPACT_THIS_TRANSIT, formatDuration(result.newFlightStayMinutes ?: 0), limit, result.newFlightCountryName.orEmpty())
                            },
                            style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("flight-impact-this-transit")
                        )
                    }
                    Text(strings.text(UiTextAviation.IMPACT_OVERRIDE_NOTE), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                }
            }
        }
    }
}

private fun randomRequestId(): String {
    val hex = "0123456789abcdef"
    fun block(n: Int) = (1..n).map { hex.random() }.joinToString("")
    return "${block(8)}-${block(4)}-4${block(3)}-a${block(3)}-${block(12)}"
}
