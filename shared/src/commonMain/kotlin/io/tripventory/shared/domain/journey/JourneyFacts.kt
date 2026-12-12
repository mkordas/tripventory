package io.tripventory.shared.domain.journey

import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingClass
import kotlinx.datetime.LocalDate

/**
 * The one bounded, read-only fact base for Curiosities, Traits, Marginalia and the Mappa Mundi (`TV-390`).
 * Every field is a primary fact (Tier A) or an honest unknown (`null`, Tier E): nothing here is evaluated, scored or fabricated.
 * Lists are in a stable order so consumers and tests are deterministic.
 */
data class JourneyFacts(
    val flights: List<JourneyFlight>,
    val presence: List<JourneyPresence>,
    val roadTrips: List<JourneyRoadTrip>,
) {
    companion object {
        val EMPTY = JourneyFacts(emptyList(), emptyList(), emptyList())
    }
}

/** An airport as it was used by one flight. [iataOnDate] is the code it carried on the flight's local date, [currentCodeHolderId] who holds that code today. */
data class JourneyAirport(
    val airportId: String,
    /** ICAO-style identifier (`current_icao_code`), if any. */
    val ident: String?,
    val currentIata: String?,
    val iataOnDate: String?,
    val currentCodeHolderId: String?,
    val latitude: Double?,
    val longitude: Double?,
    val elevationMeters: Int?,
    /** [io.tripventory.shared.offline.airports.AviationTrait] names; unknown inputs yield no trait. */
    val traits: Set<String> = emptySet(),
    val annualPassengers: Long? = null,
    val closedOn: LocalDate? = null,
)

/** One end of a flight: the airport plus the local date, IANA zone, UTC offset and UTC instant. DATE_ONLY ends carry only [localDate]. */
data class JourneyEndpoint(
    val airport: JourneyAirport,
    val localDate: LocalDate,
    val zone: String? = null,
    val utcOffset: String? = null,
    val utcMs: Long? = null,
)

data class JourneyAircraft(
    val icao: String,
    val manufacturer: String? = null,
    val propulsion: String? = null,
    val produced: Int? = null,
    val classic: Boolean? = null,
)

/**
 * One completed or diverted flight, at its actual endpoints. [aircraft] is null when no type is recorded or the type is not
 * in the catalogue. [landing] is the shared landing classification of the arrival (`TV-371`).
 */
data class JourneyFlight(
    val segmentId: String,
    val precision: FlightPrecision,
    val departure: JourneyEndpoint,
    val arrival: JourneyEndpoint,
    val landing: LandingClass,
    val aircraft: JourneyAircraft? = null,
    /** True when the flight landed somewhere other than planned (`DIVERTED`); the endpoints are already the actual ones. */
    val diverted: Boolean = false,
)

enum class PresenceSource { LANDING, VISIT, STOP }

/**
 * Dated presence in a counted country, with the fact that caused it. One row per (source fact, counted country).
 * [localDate] is null for an undated fact; [elevationMeters] is the place's catalogue elevation (no observed elevation is stored yet).
 */
data class JourneyPresence(
    val sourceId: String,
    val source: PresenceSource,
    val entityId: String,
    val entityType: GeoType?,
    val countryId: String,
    val latitude: Double?,
    val longitude: Double?,
    val elevationMeters: Int?,
    val localDate: LocalDate?,
)

/** A completed road trip. [stopIds] and [countryIds] cover the stops that resolve to a counted country, sorted and distinct. */
data class JourneyRoadTrip(
    val id: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val stopIds: List<String>,
    val countryIds: List<String>,
)
