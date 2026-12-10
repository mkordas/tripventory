package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * Post-import World Reveal summary (`TV-255`): read-time delta between the user's pre-import
 * and post-import footprint, rarity collectibles, World Sets, and 6-tier Trophies + `TP`.
 */
@Serializable
data class ImportRevealDto(
    val batchId: String,
    val importedFlightsCount: Int,
    val transitThresholdMinutes: Int = 360,
    val newlyUnlockedCountries: List<RevealCountryDto> = emptyList(),
    val excludedTransitHubs: List<RevealTransitHubDto> = emptyList(),
    val newlyUnlockedAirportsCount: Int = 0,
    /** Newly collected airports that are `EPIC..MYTHIC` or `VAULTED`, rarest first. */
    val rareAirports: List<RevealAirportDto> = emptyList(),
    /** Newly collected or notable aircraft types from this import, rarest first. */
    val fleetHighlights: List<RevealAircraftDto> = emptyList(),
    /** Curated World Sets (`SYSTEM_SET`) whose visited count increased because of this import. */
    val populatedWorldSets: List<RevealWorldSetDto> = emptyList(),
    /** 6-tier Achievement trophies retroactively unlocked by this import. */
    val unlockedTrophies: List<RevealTrophyDto> = emptyList(),
    val tpBefore: Int = 0,
    val tpAfter: Int = 0,
    val tpDelta: Int = 0,
    val entityTpDelta: Int = 0,
    val trophyTpDelta: Int = 0
) {
    val hasAnyHighlights: Boolean
        get() = newlyUnlockedCountries.isNotEmpty() ||
            excludedTransitHubs.isNotEmpty() ||
            newlyUnlockedAirportsCount > 0 ||
            rareAirports.isNotEmpty() ||
            fleetHighlights.isNotEmpty() ||
            populatedWorldSets.isNotEmpty() ||
            unlockedTrophies.isNotEmpty() ||
            tpDelta > 0
}

@Serializable
data class RevealCountryDto(
    val geoEntityId: String,
    val name: String,
    val isoAlpha2: String? = null,
    val isoAlpha3: String? = null,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    /** `RarityTier.name` (`COMMON`..`MYTHIC`) when visitor figure is known; null otherwise. */
    val rarityTier: String? = null
)

/** A transit-only hub whose arrival did not count its country because the layover was below the transit threshold. */
@Serializable
data class RevealTransitHubDto(
    val airportGeoEntityId: String,
    val iataCode: String?,
    val airportName: String,
    val countryName: String? = null,
    val transitLandingsCount: Int = 1
)

@Serializable
data class RevealAirportDto(
    val geoEntityId: String,
    val iataCode: String?,
    val name: String,
    val cityName: String? = null,
    val countryName: String? = null,
    /** `RarityTier.name` (`EPIC`, `LEGENDARY`, `MYTHIC`, or historic tier when [vaulted] is true). */
    val rarityTier: String,
    val vaulted: Boolean = false,
    /** `AviationTrait.name` values (e.g. `HIGH_ELEVATION`, `SHORT_RUNWAY`, `UNUSUAL_SURFACE`, `SPECIAL_APPROACH`). */
    val traits: List<String> = emptyList()
)

@Serializable
data class RevealAircraftDto(
    val typeCode: String,
    val label: String,
    /** `RarityTier.name` when known in the aircraft catalogue; null otherwise. */
    val rarityTier: String? = null,
    val flightsCount: Int,
    val isNewType: Boolean = true
)

@Serializable
data class RevealWorldSetDto(
    val collectionId: String,
    val systemCode: String? = null,
    val name: String,
    val nameKey: String? = null,
    val beforeCount: Int,
    val afterCount: Int,
    val delta: Int,
    val totalCount: Int
)

@Serializable
data class RevealTrophyDto(
    val familyId: String,
    val titleKey: String,
    val setId: String,
    /** `RarityTier.name` (`COMMON`..`MYTHIC`). */
    val tier: String,
    val threshold: Int,
    val collected: Int,
    val trophyBonusTp: Int
)
