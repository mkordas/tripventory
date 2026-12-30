package io.tripventory.compose.aircraft

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.AviationSummary
import io.tripventory.compose.FlightDetailPanel
import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextAviation
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.flight.FleetEntry

/** Name of a type for people, or its designator when the catalogue has no name for it. */
private fun AircraftType.label(): String = iata.firstNotNullOfOrNull(FlightReferenceNames::aircraftName) ?: FlightReferenceNames.aircraftName(icao) ?: names.firstOrNull() ?: icao

/** Says how much of the picture is known. A composed livery is never presented as the real one. */
private fun AircraftAppearance.note(strings: UiStrings): String = strings.text(when {
    finOnly -> UiTextAviation.AIRCRAFT_NOTE_TYPE
    livery.fidelity == LiveryFidelity.AIRFRAME -> UiTextAviation.AIRCRAFT_NOTE_AIRFRAME
    livery.fidelity == LiveryFidelity.AIRLINE -> UiTextAviation.AIRCRAFT_NOTE_AIRLINE
    livery.fidelity == LiveryFidelity.COMPOSED -> UiTextAviation.AIRCRAFT_NOTE_COMPOSED
    else -> UiTextAviation.AIRCRAFT_NOTE_NEUTRAL
})

internal fun AircraftAppearance.description(strings: UiStrings): String {
    val model = type?.label()
    val airline = airlineName?.takeIf { livery.fidelity != LiveryFidelity.NEUTRAL }
    return when {
        model == null -> strings.text(UiTextAviation.AIRCRAFT_TAIL_OF, airline.orEmpty())
        airline == null -> model
        else -> strings.text(UiTextAviation.AIRCRAFT_IN_COLOURS, model, airline)
    }
}

private fun portraitRatio(finOnly: Boolean) = if (finOnly) 2.6f else 2.05f

/** Holds the height of the portrait while the tables are read, and says nothing. */
@Composable
private fun PortraitPlaceholder(finOnly: Boolean, strings: UiStrings) {
    FlightDetailPanel(Modifier.clearAndSetSemantics {}, "", TripventoryIcons.Flight) {
        Spacer(Modifier.fillMaxWidth().aspectRatio(portraitRatio(finOnly)))
        Text(strings.text(if (finOnly) UiTextAviation.AIRCRAFT_NOTE_TYPE else UiTextAviation.AIRCRAFT_NOTE_AIRLINE), style = MaterialTheme.typography.bodySmall, color = Color.Transparent)
    }
}

/** The aircraft of one flight. Shown only when its type or its airline is known; an unknown type shows the tail alone and names no model. */
@Composable
internal fun FlightAircraftPortrait(flight: SavedFlightOption, strings: UiStrings) {
    val studio = rememberAircraftStudio()
    if (studio == null) {
        // The buttons below must not move under a finger when the tables arrive a moment later.
        if (!flight.aircraftTypeCode.isNullOrBlank() || !flight.routeOperatorCode.isNullOrBlank() || !flight.carrierCode.isNullOrBlank() || flight.flightNumber.isNotBlank()) PortraitPlaceholder(flight.aircraftTypeCode.isNullOrBlank(), strings)
        return
    }
    val look = remember(studio, flight.aircraftTypeCode, flight.actualAircraftRegistration, flight.routeOperatorCode, flight.carrierCode, flight.flightNumber,
        flight.actualDepartureLocal, flight.scheduledDepartureLocal, flight.departureSpanStart) { AircraftFlights.appearance(studio, flight) } ?: return
    // A bare neutral tail would say nothing at all.
    if (look.finOnly && look.livery.fidelity == LiveryFidelity.NEUTRAL) return
    AircraftMemoryEffect()
    FlightDetailPanel(Modifier.testTag("flight-aircraft-portrait"), look.type?.label() ?: look.airlineName.orEmpty(), TripventoryIcons.Flight) {
        AircraftStage(studio, look, look.description(strings), strings.text(UiTextAviation.AIRCRAFT_TURN_LEFT), strings.text(UiTextAviation.AIRCRAFT_TURN_RIGHT),
            Modifier.fillMaxWidth().aspectRatio(portraitRatio(look.finOnly)).testTag("flight-aircraft-stage"))
        Text(look.note(strings), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("flight-aircraft-note"))
    }
}

/** One airline the traveller flew with. */
internal class AirlineShelfEntry(val slug: String, val name: String, val flights: Int, val look: AircraftAppearance)

/** Pictures for the fleet, chosen from the traveller's own flights. */
internal class AircraftShelf(val looks: Map<String, AircraftAppearance>, val airlines: List<AirlineShelfEntry>) {
    companion object {
        val EMPTY = AircraftShelf(emptyMap(), emptyList())

        fun build(studio: AircraftStudio, fleet: List<FleetEntry>, flights: List<AircraftFlight>): AircraftShelf {
            val looks = LinkedHashMap<String, AircraftAppearance>()
            // Neighbouring cards should not all wear the same colours.
            val recent = ArrayDeque<String>()
            for (entry in fleet) {
                val type = studio.resolver.type(entry.typeCode) ?: continue
                val airline = studio.selector.airlineFor(type, flights, recent.toSet())
                looks[entry.typeCode] = studio.resolver.of(type, airline) ?: continue
                if (airline != null) recent.addLast(airline)
                if (recent.size > 3) recent.removeFirst()
            }
            val airlines = flights.filter { it.slug != null }.groupBy { it.slug!! }.mapNotNull { (slug, own) ->
                val look = studio.resolver.of(studio.selector.typeFor(slug, flights), slug) ?: return@mapNotNull null
                AirlineShelfEntry(slug, look.airlineName ?: own.firstNotNullOfOrNull { it.airline } ?: slug, own.size, look)
            }.sortedWith(compareByDescending<AirlineShelfEntry> { it.flights }.thenBy { it.name })
            return AircraftShelf(looks, airlines)
        }
    }
}

/** The text of a card with its aircraft: beside it when there is room, and above it on a phone. */
@Composable
internal fun AircraftCardLayout(studio: AircraftStudio?, look: AircraftAppearance?, strings: UiStrings, content: @Composable () -> Unit) {
    if (studio == null || look == null) return content()
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        if (maxWidth >= 460.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f)) { content() }
                AircraftPicture(studio, look, look.description(strings), Modifier.width(236.dp).height(112.dp).testTag("aircraft-picture"))
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AircraftPicture(studio, look, look.description(strings), Modifier.fillMaxWidth().aspectRatio(2.2f).testTag("aircraft-picture"))
            content()
        }
    }
}

/** Airlines of the completed flights, the most flown first, each with an aircraft in its livery. */
@Composable
internal fun PersonalAirlinesShelf(studio: AircraftStudio, airlines: List<AirlineShelfEntry>, strings: UiStrings) {
    if (airlines.isEmpty()) return
    Column(Modifier.fillMaxWidth().testTag("personal-airlines")) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant)
        AviationSummary(TripventoryIcons.Flight, MaterialTheme.colorScheme.primary, strings.text(UiTextAviation.AIRLINES_TITLE), strings.text(UiTextAviation.AIRLINES_INTRO))
        Column(Modifier.padding(horizontal = 16.dp)) {
            for (airline in airlines) Surface(
                shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp).testTag("airline-card-${airline.slug}"),
            ) {
                Column(Modifier.padding(14.dp)) {
                    AircraftCardLayout(studio, airline.look, strings) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(airline.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(strings.text(UiTextAviation.FLEET_FLIGHTS, airline.flights), style = MaterialTheme.typography.bodySmall)
                            airline.look.type?.let { Text(it.label(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                }
            }
        }
    }
}

/** Whose colours the aircraft of a fleet card wears. */
@Composable
internal fun AircraftColoursLine(look: AircraftAppearance?, strings: UiStrings) {
    val airline = look?.airlineName?.takeIf { look.livery.fidelity != LiveryFidelity.NEUTRAL } ?: return
    Text(strings.text(UiTextAviation.AIRCRAFT_COLOURS_OF, airline), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
