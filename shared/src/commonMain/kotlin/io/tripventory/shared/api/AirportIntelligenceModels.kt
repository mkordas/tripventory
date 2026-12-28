package io.tripventory.shared.api

import kotlinx.serialization.Serializable

@Serializable
data class AirportDirectoryItemDto(
    val geoEntityId: String,
    val sourceIdent: String? = null,
    val iataCode: String? = null,
    val icaoCode: String? = null,
    val name: String,
    val cityName: String? = null,
    val countryName: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val lifecycleStatus: String,
    val timeZoneId: String? = null,
    val websiteUrl: String? = null,
    val wikipediaUrl: String? = null,
    val countryFlag: AirportCountryFlagDto? = null
) {
    val lookupIdentifier: String?
        get() = iataCode ?: icaoCode ?: sourceIdent
}

/** Display-only canonical territory; not a visited-country assertion. */
@Serializable
data class AirportCountryFlagDto(
    val geoEntityId: String,
    val name: String,
    val mapKey: String,
    val isoAlpha2: String? = null,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null
)

@Serializable
data class AirportProfileDto(
    val airport: AirportDirectoryItemDto,
    val mapUrl: String? = null,
    val weather: AirportWeatherDto? = null,
    val flightBoard: AirportFlightBoardDto? = null,
    val passengerStatistics: AirportPassengerStatisticsDto? = null,
    val enplanements: AirportEnplanementsDto? = null,
    /** TV-1215: optional runway strips; null on older responses. Corrupt rows are dropped, never fatal. */
    @Serializable(with = AirportRunwayListSerializer::class)
    val runways: List<AirportRunwayDto>? = null,
    val flightBoardAvailable: Boolean = false
) {
    val hasFlightBoard: Boolean get() = flightBoardAvailable || flightBoard != null
}

@Serializable
data class AirportEnplanementsDto(val boardings: Long, val year: Int, val sourceUrl: String? = null)

@Serializable
data class AirportPassengerStatisticsDto(
    val passengers: Long = 0,
    val year: Int,
    val sourceUrl: String? = null
)

@Serializable
data class AirportWeatherDto(
    val sourceCode: String = "NOAA_AWC",
    val observedAt: String? = null,
    val temperatureC: Double? = null,
    val windDirectionDegrees: Int? = null,
    val windSpeedKnots: Int? = null,
    val visibilityStatuteMiles: String? = null,
    val flightCategory: String? = null,
    val metarRaw: String? = null,
    val tafRaw: String? = null
)

@Serializable
data class AirportFlightBoardDto(
    val sourceCode: String,
    val refreshedAt: String,
    val departures: List<AirportBoardFlightDto> = emptyList(),
    val arrivals: List<AirportBoardFlightDto> = emptyList(),
    val delayIndex: AirportDelayIndexDto? = null
)

@Serializable
data class AirportBoardFlightDto(
    val flightNumber: String,
    val airlineName: String? = null,
    val direction: String,
    val otherAirportCode: String? = null,
    val otherAirportName: String? = null,
    val scheduledTimeLocal: String? = null,
    val estimatedTimeLocal: String? = null,
    val terminal: String? = null,
    val gate: String? = null,
    val status: String? = null,
    val delayMinutes: Int? = null,
    val isCodeshare: Boolean = false,
    val scheduledDepartureUtc: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null
)

@Serializable
data class AirportDelayIndexDto(
    val level: String,
    val disruptedPercentage: Int,
    val disruptedFlights: Int,
    val totalFlights: Int,
    val averageDelayMinutes: Int? = null,
    val methodology: String
)

/** One other endpoint of the selected airport, with separate inbound (other → selected) and outbound (selected → other) counts. */
@Serializable
data class AirportConnectionDto(
    val otherAirportId: String? = null,
    val otherIataCode: String,
    // The server leaves zero-valued fields out of its JSON, so every count defaults to 0.
    val outboundCount: Int = 0,
    val inboundCount: Int = 0
) {
    val totalCount: Int get() = outboundCount + inboundCount
}

/** TV-358: the user's own actual flights at one airport, grouped by the other endpoint; [neighbors] holds the top five. */
@Serializable
data class AirportConnectionsDto(
    val airportId: String,
    val neighbors: List<AirportConnectionDto> = emptyList(),
    /** Distinct other endpoints beyond [neighbors]. */
    val remainingDistinct: Int = 0,
    /** Eligible flights whose other endpoint could not be resolved; excluded from the ranking, never guessed. */
    val unknownEndpointFlights: Int = 0
)

@Serializable
data class AirportConnectionFlightDto(
    val flightId: String,
    val flightNumber: String?,
    /** OUTBOUND (selected airport is the origin) or INBOUND. */
    val direction: String,
    val status: String,
    val originIata: String,
    val destinationIata: String,
    val effectiveDepartureDateLocal: String
)

@Serializable
data class AirportConnectionFlightsPageDto(
    val items: List<AirportConnectionFlightDto> = emptyList(),
    val page: Int = 0,
    val pageSize: Int = 0,
    val totalCount: Long = 0,
    val hasNext: Boolean = false
)

/**
 * TV-347: one private "Lost to Time" contact. A flown endpoint (stored airport id, resolved by date at import) whose airport is
 * CLOSED with a vault row, and whose recorded local day is strictly before [closedOn]. Carries no tier, points or aircraft claim.
 */
@Serializable
data class LostToTimeContactDto(
    val flightId: String,
    val flightNumber: String? = null,
    val airportId: String,
    val airportName: String,
    /** The code the airport held on [localDate]; null when no dated code is known. */
    val iataCode: String? = null,
    /** DEPARTURE (takeoff there, dated by departure day) or ARRIVAL (actual landing there, dated by landing day). */
    val contact: String,
    val localDate: String,
    val closedOn: String,
    val closureSource: String
)

@Serializable
data class LostToTimeShelfDto(
    val items: List<LostToTimeContactDto> = emptyList(),
    /** Contacts beyond the bounded [items] list. */
    val remaining: Int = 0
)

/** Read-only snapshot. An unmatched leg can still show its airport pair. */
@Serializable
data class BoardRadarDto(
    val origin: FlightJourneyAirportDto? = null,
    val destination: FlightJourneyAirportDto? = null,
    val refreshedAt: String? = null,
    val status: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null,
    val departureGate: String? = null,
    val arrivalGate: String? = null,
    val aircraft: String? = null,
    val diversion: String? = null,
    val actualDestination: FlightJourneyAirportDto? = null,
    val observedAt: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val heading: Double? = null,
    val altitudeMeters: Int? = null,
    val speedKmh: Int? = null,
    val automaticRefresh: Boolean = false,
    /** Provider identity from the server response; catalogue-only fallback has no source. */
    val sourceCode: String? = null
)
