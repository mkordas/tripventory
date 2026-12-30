package io.tripventory.geography.api

import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.geography.application.AirportCatalogService
import io.tripventory.geography.application.AirportIntelligenceService
import io.tripventory.geography.application.AirportSnapshot
import io.tripventory.geography.application.AirportSnapshotService
import io.tripventory.geography.domain.Airport
import io.tripventory.identity.demo.isDemoAuthentication
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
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
    private val intelligence: AirportIntelligenceService,
    private val snapshots: AirportSnapshotService
) {
    /**
     * Full IATA airport list for offline use. The version doubles as the ETag: a client that sends it in
     * `If-None-Match` gets 304 and keeps its local copy.
     */
    @GetMapping("/snapshot")
    fun snapshot(@RequestHeader(name = "If-None-Match", required = false) ifNoneMatch: String?): ResponseEntity<AirportSnapshotResponse> {
        val snapshot = snapshots.snapshot()
        val etag = "\"${snapshot.version}\""
        val unchanged = ifNoneMatch?.split(',')?.map { it.trim().removePrefix("W/") }?.any { it == etag || it == "*" } == true
        val base = ResponseEntity.status(if (unchanged) HttpStatus.NOT_MODIFIED else HttpStatus.OK)
            .eTag(etag)
            .cacheControl(CacheControl.noCache())
        return if (unchanged) base.build() else base.body(snapshot.toResponse())
    }

    @GetMapping
    fun search(
        @RequestParam query: String,
        @RequestParam(defaultValue = "12") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<AirportResponse> = airports.searchIataAirports(query, limit, acceptLanguage ?: "en")
        .map { it.toResponse() }

    @GetMapping("/directory")
    fun directory(
        @RequestParam query: String,
        @RequestParam(defaultValue = "15") limit: Int,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): List<AirportDirectoryItemResponse> = airports.search(query, limit, acceptLanguage ?: "en")
        .map(intelligence::directoryItem)

    @GetMapping("/{identifier}/board")
    fun board(
        @PathVariable identifier: String,
        @RequestParam airportId: UUID,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): ResponseEntity<AirportFlightBoardResponse> {
        val board = intelligence.board(identifier, airportId, acceptLanguage ?: "en", includeLiveData = !isDemoAuthentication())
        val response = ResponseEntity.status(if (board == null) HttpStatus.NO_CONTENT else HttpStatus.OK)
            .cacheControl(CacheControl.noStore())
        return if (board == null) response.build() else response.body(board)
    }

    @GetMapping("/{identifier}")
    fun profile(
        @PathVariable identifier: String,
        @RequestHeader(name = "Accept-Language", required = false) acceptLanguage: String?
    ): AirportProfileResponse = intelligence.profile(identifier, acceptLanguage ?: "en", includeLiveData = !isDemoAuthentication())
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

data class AirportSnapshotResponse(
    val version: String,
    val airports: List<AirportSnapshotEntryResponse>,
    val publishedScoresAvailable: Boolean = true
)

data class AirportSnapshotEntryResponse(
    val geoEntityId: UUID,
    val iataCode: String,
    val icaoCode: String?,
    val name: String,
    val cityName: String?,
    val countryName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val timeZoneId: String?,
    val lifecycleStatus: String,
    val annualPassengers: Long?,
    val passengersYear: Int?,
    /** AirportRarity v2: `RarityTier` name or null, VAULTED flag, `AviationTrait` names and the `AirportRarityExplanation` code. */
    val rarityTier: String?,
    val isVaulted: Boolean,
    val aviationTraits: List<String>,
    val rarityExplanation: String,
    val elevationMeters: Int? = null,
    val score: PublishedSightScore? = null
)

private fun AirportSnapshot.toResponse() = AirportSnapshotResponse(
    version,
    airports.map {
        val rarity = AirportSnapshotService.assess(it)
        AirportSnapshotEntryResponse(
            it.geoEntityId, requireNotNull(it.iataCode), it.icaoCode, it.name, it.cityName, it.countryName,
            it.latitude, it.longitude, it.timeZoneId, it.lifecycleStatus, it.annualPassengers, it.passengersYear,
            rarity.tier?.name, rarity.isVaulted, rarity.traits.map { t -> t.name }.sorted(), rarity.explanationCode.name,
            it.elevationMeters, scores[it.geoEntityId]
        )
    }
)
