package io.tripventory.geography.api

import java.time.Instant
import java.util.UUID

data class AirportDirectoryItemResponse(
    val geoEntityId: UUID,
    val sourceIdent: String?,
    val iataCode: String?,
    val icaoCode: String?,
    val name: String,
    val cityName: String?,
    val countryName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val lifecycleStatus: String,
    val timeZoneId: String?,
    val websiteUrl: String?,
    val wikipediaUrl: String?,
    val countryFlag: AirportCountryFlagResponse? = null
)

data class AirportCountryFlagResponse(
    val geoEntityId: UUID,
    val name: String,
    val mapKey: String,
    val isoAlpha2: String?,
    val flagEmoji: String?,
    val flagAssetKey: String?
)

data class AirportProfileResponse(
    val airport: AirportDirectoryItemResponse,
    val mapUrl: String?,
    val weather: AirportWeatherResponse?,
    val flightBoard: AirportFlightBoardResponse?,
    val passengerStatistics: AirportPassengerStatisticsResponse? = null,
    val enplanements: AirportEnplanementsResponse? = null,
    val runways: List<AirportRunwayResponse>? = null,
    val flightBoardAvailable: Boolean = false
)

data class AirportRunwayResponse(
    val runwayId: String,
    val sourceEdition: String,
    val lengthMeters: Double?,
    val widthMeters: Double?,
    val surface: String?,
    val lighted: Boolean?,
    val closed: Boolean?,
    val le: AirportRunwayEndResponse,
    val he: AirportRunwayEndResponse
)

data class AirportRunwayEndResponse(
    val designator: String?,
    val latitude: Double?,
    val longitude: Double?,
    val elevationMeters: Double?,
    val trueHeadingDegrees: Double?,
    val displacedThresholdMeters: Double?
)

data class AirportEnplanementsResponse(val boardings: Long, val year: Int, val sourceUrl: String? = null)

data class AirportPassengerStatisticsResponse(
    val passengers: Long,
    val year: Int,
    val sourceUrl: String?
)

data class AirportWeatherResponse(
    val sourceCode: String = "NOAA_AWC",
    val observedAt: String?,
    val temperatureC: Double?,
    val windDirectionDegrees: Int?,
    val windSpeedKnots: Int?,
    val visibilityStatuteMiles: String?,
    val flightCategory: String?,
    val metarRaw: String?,
    val tafRaw: String?
)

data class AirportFlightBoardResponse(
    val sourceCode: String,
    val refreshedAt: Instant,
    val departures: List<AirportBoardFlightResponse>,
    val arrivals: List<AirportBoardFlightResponse>,
    val delayIndex: AirportDelayIndexResponse?
)

data class AirportBoardFlightResponse(
    val flightNumber: String,
    val airlineName: String?,
    val direction: String,
    val otherAirportCode: String?,
    val otherAirportName: String?,
    val scheduledTimeLocal: String?,
    val estimatedTimeLocal: String?,
    val terminal: String?,
    val gate: String?,
    val status: String?,
    val delayMinutes: Int?,
    val isCodeshare: Boolean = false,
    val scheduledDepartureUtc: String? = null,
    val departureLocal: String? = null,
    val arrivalLocal: String? = null
)

data class AirportDelayIndexResponse(
    val level: String,
    val disruptedPercentage: Int,
    val disruptedFlights: Int,
    val totalFlights: Int,
    val averageDelayMinutes: Int?,
    val methodology: String
)
