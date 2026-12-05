package io.tripventory.geography.api

import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportIntelligenceService
import io.tripventory.geography.domain.Airport
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

@RestController
@RequestMapping("/api/v1/airports")
class AirportController(
    private val airports: AirportCatalogService,
    private val intelligence: AirportIntelligenceService
) {
    @GetMapping
    fun search(
        @RequestParam query: String,
        @RequestParam(defaultValue = "12") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<AirportResponse> = airports.search(query, limit, acceptLanguage ?: "en")
        // Flight endpoints require a current IATA code. The directory below intentionally does not.
        .filter { !it.iataCode.isNullOrBlank() }
        .map { it.toResponse() }

    @GetMapping("/directory")
    fun directory(
        @RequestParam query: String,
        @RequestParam(defaultValue = "15") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<AirportDirectoryItemResponse> = airports.search(query, limit, acceptLanguage ?: "en")
        .map(intelligence::directoryItem)

    @GetMapping("/{identifier}")
    fun profile(
        @PathVariable identifier: String,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): AirportProfileResponse = intelligence.profile(identifier, acceptLanguage ?: "en")
}

data class AirportResponse(
    val geoEntityId: UUID,
    val iataCode: String,
    val icaoCode: String?,
    val name: String,
    val cityName: String?,
    val countryName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val lifecycleStatus: String,
    val timeZoneId: String?
)

private fun Airport.toResponse() = AirportResponse(
    geoEntityId, requireNotNull(iataCode), icaoCode, name, cityName, countryName, latitude, longitude, lifecycleStatus, timeZoneId
)
