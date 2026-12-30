package io.tripventory.geography.application

import io.tripventory.common.regionalFlagEmoji
import io.tripventory.geography.api.AirportDirectoryItemResponse
import io.tripventory.geography.api.AirportFlightBoardResponse
import io.tripventory.geography.api.AirportCountryFlagResponse
import io.tripventory.geography.api.AirportEnplanementsResponse
import io.tripventory.geography.api.AirportProfileResponse
import io.tripventory.geography.api.AirportPassengerStatisticsResponse
import io.tripventory.geography.domain.Airport
import io.tripventory.geography.api.AirportRunwayResponse
import java.util.UUID
import org.springframework.beans.factory.ObjectProvider
import org.springframework.stereotype.Service

interface AirportFlightBoardProvider {
    fun load(airport: Airport): io.tripventory.geography.api.AirportFlightBoardResponse?
}

interface AirportRunwayReader {
    fun forAirport(airportId: UUID): List<AirportRunwayResponse>
}

@Service
class AirportIntelligenceService(
    private val airports: AirportCatalogService,
    private val runways: AirportRunwayReader,
    private val weather: AirportWeatherService,
    private val flightBoards: ObjectProvider<AirportFlightBoardProvider>
) {
    fun profile(identifier: String, languageTag: String, includeLiveData: Boolean = true): AirportProfileResponse {
        val airport = airports.requireByIdentifier(identifier, languageTag)
        val mapUrl = if (airport.latitude != null && airport.longitude != null) {
            "https://www.openstreetmap.org/?mlat=${airport.latitude}&mlon=${airport.longitude}#map=12/${airport.latitude}/${airport.longitude}"
        } else null
        return AirportProfileResponse(
            airport = airport.toDirectoryItem(),
            mapUrl = mapUrl,
            runways = runways.forAirport(airport.geoEntityId).takeIf { it.isNotEmpty() },
            weather = if (includeLiveData) weather.current(airport) else null,
            // Profile/search/Connect reads never spend a board provider request.
            // Private demo must not expose or activate paid live data.
            flightBoard = null,
            flightBoardAvailable = includeLiveData && boardEligible(airport) && flightBoards.getIfAvailable() != null,
            enplanements = airport.annualEnplanements?.let { boardings ->
                airport.enplanementsYear?.let { year ->
                    AirportEnplanementsResponse(boardings, year, airport.enplanementsSource?.takeIf {
                        it.startsWith("https://") && !it.startsWith("https://example.invalid/")
                    })
                }
            },
            passengerStatistics = airport.annualPassengers?.let { passengers ->
                airport.passengersYear?.let { year ->
                    AirportPassengerStatisticsResponse(passengers, year, airport.passengersSource?.takeIf { it.startsWith("https://") })
                }
            }
        )
    }

    fun board(identifier: String, airportId: UUID, languageTag: String, includeLiveData: Boolean = true): AirportFlightBoardResponse? {
        if (!includeLiveData) return null
        val airport = airports.requireByIdentifier(identifier, languageTag)
        if (airport.geoEntityId != airportId || !boardEligible(airport)) return null
        return runCatching { flightBoards.getIfAvailable()?.load(airport) }.getOrNull()
    }

    private fun boardEligible(airport: Airport): Boolean =
        airport.lifecycleStatus == "ACTIVE" && (airport.icaoCode != null || airport.iataCode != null) &&
            airport.timeZoneId?.let { runCatching { java.time.ZoneId.of(it) }.isSuccess } == true

    fun directoryItem(airport: Airport): AirportDirectoryItemResponse = airport.toDirectoryItem()

    private fun Airport.toDirectoryItem() = AirportDirectoryItemResponse(
        geoEntityId = geoEntityId,
        sourceIdent = sourceIdent,
        iataCode = iataCode,
        icaoCode = icaoCode,
        name = name,
        cityName = cityName,
        countryName = countryName,
        latitude = latitude,
        longitude = longitude,
        lifecycleStatus = lifecycleStatus,
        timeZoneId = timeZoneId,
        websiteUrl = safeWebUrl(websiteUrl),
        wikipediaUrl = safeWebUrl(wikipediaUrl),
        countryFlag = countryFlag?.let { flag ->
            AirportCountryFlagResponse(flag.geoEntityId, flag.name, flag.mapKey, flag.isoAlpha2,
                regionalFlagEmoji(flag.isoAlpha2),
                flag.flagAssetKey)
        }
    )

    private fun safeWebUrl(value: String?): String? =
        value?.trim()?.takeIf { it.startsWith("https://", true) || it.startsWith("http://", true) }
}
