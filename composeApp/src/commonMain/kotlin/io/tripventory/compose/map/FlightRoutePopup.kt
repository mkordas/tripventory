package io.tripventory.compose.map

import io.tripventory.compose.UiTextAviation
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiText
import io.tripventory.shared.flight.FlightRoute
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteStyle

/** Small card naming the origin and destination of a tapped route. Tap it to dismiss. */
@Composable
internal fun FlightRoutePopup(route: FlightRoute, map: FlightRouteMap, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val strings = LocalUiStrings.current
    val origin = airportLabel(route.originIata, map, strings)
    val destination = airportLabel(route.destinationIata, map, strings)
    val status = strings.text(
        when (route.style) {
            FlightRouteStyle.COMPLETED -> UiTextAviation.FM_POPUP_COMPLETED
            FlightRouteStyle.PLANNED -> UiTextAviation.FM_POPUP_PLANNED
            FlightRouteStyle.UNCONFIRMED -> UiTextAviation.FM_POPUP_UNCONFIRMED
        }
    )
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        tonalElevation = 4.dp,
        shadowElevation = 4.dp,
        modifier = modifier.clickable(onClick = onDismiss).testTag("flight-route-popup")
            .semantics(mergeDescendants = true) { contentDescription = strings.text(UiTextAviation.FM_POPUP_DESCRIPTION, origin, destination) }
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Text(strings.text(UiTextAviation.FM_POPUP_ORIGIN, origin), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextAviation.FM_POPUP_DESTINATION, destination), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            Text(
                strings.text(UiTextAviation.FM_POPUP_DETAIL, status, route.flightCount),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

private fun airportLabel(iata: String, map: FlightRouteMap, strings: io.tripventory.compose.UiStrings): String =
    map.airportLabels[iata]?.let { strings.text(UiTextAviation.FM_POPUP_AIRPORT, iata, it) } ?: iata
