package io.tripventory.compose.aviation

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightAircraftRegistrationCopyRow
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.shared.domain.SavedFlightOption

/**
 * Enhanced aircraft card for Flight Details with 2D planform illustration, registration copy,
 * and direct link to the canonical Aircraft Passport.
 */
@Composable
internal fun FlightDetailAircraftPanel(
    flight: SavedFlightOption,
    strings: UiStrings,
    namesLoaded: Boolean,
    onOpenAircraft: ((String) -> Unit)? = null,
) {
    val type = flight.aircraftTypeCode?.trim()?.uppercase()?.takeIf(String::isNotEmpty)
    val registration = flight.actualAircraftRegistration?.trim()?.takeIf(String::isNotEmpty)
    val modelName = type?.let { (if (namesLoaded) FlightReferenceNames.aircraftName(it) else null) ?: it }
    val collected = flight.status == "COMPLETED" || flight.status == "DIVERTED"

    Surface(
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.fillMaxWidth().testTag("flight-detail-aircraft"),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AircraftCardIllustration(
                    icao = type,
                    rarity = null,
                    collected = collected,
                    isLegacy = false,
                    modifier = Modifier.size(width = 76.dp, height = 58.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        strings.text(UiTextAviation.FLIGHTD_PLANE_TITLE),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        modelName ?: strings.text(UiTextAviation.FLIGHTD_PLANE_UNKNOWN),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (type != null && modelName != type) {
                        Text(type, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            registration?.let { value ->
                FlightAircraftRegistrationCopyRow(value, strings) { display, action ->
                    Column {
                        Text(
                            strings.text(UiTextAviation.FLIGHTD_PLANE_REGISTRATION),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(display, modifier = action, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    }
                }
            }
            if (type != null && onOpenAircraft != null) {
                TextButton(
                    onClick = { onOpenAircraft(type) },
                    modifier = Modifier.heightIn(min = 40.dp).testTag("flight-detail-open-aircraft-passport"),
                ) {
                    Text(strings.text(UiTextAviationCollection.OPEN_PASSPORT))
                }
            }
        }
    }
}
