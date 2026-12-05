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
    val wikipediaUrl: String? = null
) {
    val lookupIdentifier: String?
        get() = iataCode ?: icaoCode ?: sourceIdent
}

@Serializable
data class AirportProfileDto(
    val airport: AirportDirectoryItemDto,
    val mapUrl: String? = null,
    val weather: AirportWeatherDto? = null,
    val flightBoard: AirportFlightBoardDto? = null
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
    val isCodeshare: Boolean = false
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
