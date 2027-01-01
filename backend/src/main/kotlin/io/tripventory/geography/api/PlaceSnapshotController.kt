package io.tripventory.geography.api

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.geography.application.PlaceSnapshot
import io.tripventory.geography.application.PlaceSnapshotService
import org.springframework.http.CacheControl
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.UUID

/**
 * ETag-versioned offline snapshot of World Set entities, national capitals, World Top Cities 250,
 * and top core cities for offline Trip stops and Check-Ins (TV-261, OD-11).
 */
@RestController
@RequestMapping("/api/v1/places")
class PlaceSnapshotController(private val snapshots: PlaceSnapshotService) {
    @GetMapping("/snapshot")
    fun snapshot(
        @RequestHeader(name = "If-None-Match", required = false) ifNoneMatch: String?
    ): ResponseEntity<PlaceSnapshotResponse> {
        val snapshot = snapshots.snapshot()
        val etag = "\"${snapshot.version}\""
        val unchanged = ifNoneMatch?.split(',')?.map { it.trim().removePrefix("W/") }?.any { it == etag || it == "*" } == true
        val base = ResponseEntity.status(if (unchanged) HttpStatus.NOT_MODIFIED else HttpStatus.OK)
            .eTag(etag)
            .cacheControl(CacheControl.noCache())
        return if (unchanged) base.build() else base.body(snapshot.toResponse())
    }
}

data class PlaceSnapshotResponse(
    val version: String,
    val places: List<PlaceSnapshotEntryResponse>,
    val exploreEdition: ExploreEdition? = null
)

data class PlaceSnapshotEntryResponse(
    val geoEntityId: UUID,
    val entityType: String,
    val name: String,
    val countryName: String?,
    val countryIso3: String?,
    val lifecycleStatus: String,
    val latitude: Double?,
    val longitude: Double?,
    val categoryCode: String?,
    val rarityTier: String?,
    val withinCityBoundaryParentId: UUID?,
    val parentCountryIds: List<UUID>,
    val worldSetCodes: List<String>,
    val searchRank: Long?,
    val explore: ExploreMetadata? = null,
    val localizedNames: Map<String, String> = emptyMap()
)

private fun PlaceSnapshot.toResponse() = PlaceSnapshotResponse(
    version = version,
    exploreEdition = exploreEdition,
    places = places.map {
        PlaceSnapshotEntryResponse(
            geoEntityId = it.geoEntityId,
            entityType = it.entityType,
            name = it.name,
            countryName = it.countryName,
            countryIso3 = it.countryIso3,
            lifecycleStatus = it.lifecycleStatus,
            latitude = it.latitude,
            longitude = it.longitude,
            categoryCode = it.categoryCode,
            rarityTier = it.rarityTier?.name,
            withinCityBoundaryParentId = it.withinCityBoundaryParentId,
            parentCountryIds = it.parentCountryIds,
            worldSetCodes = it.worldSetCodes,
            searchRank = it.searchRank,
            explore = it.explore,
            localizedNames = it.localizedNames
        )
    }
)
