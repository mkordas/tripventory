package io.tripventory.shared.api

import io.tripventory.shared.domain.RarityTier
import kotlinx.serialization.Serializable

enum class RarestFindKind { COUNTRY, AIRPORT, SIGHT }

/** One confirmed, canonical collectible. Traffic is comparable only within its domain. */
@Serializable
data class RarestFindDto(
    val geoEntityId: String,
    val kind: RarestFindKind,
    val name: String,
    val tier: RarityTier,
    val vaulted: Boolean = false,
    val annualVolume: Long? = null,
    val volumeYear: Int? = null,
    val flagMapKey: String? = null,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    val airportCode: String? = null,
    val airportExplanation: String? = null,
    val categoryCode: String? = null,
    val artKey: String? = null,
    val unescoKind: String? = null,
    val visitorSource: String? = null,
    val hubDistanceKm: Long? = null,
    val elevationMeters: Int? = null,
    val roadlessIsland: Boolean = false,
    val countryRarity: RarityTier? = null,
    val isUnesco: Boolean = false,
    val airportCountryName: String? = null
)

/** Owner-only, all-time, at most three rows; no global popularity or fabricated personal counts. */
@Serializable
data class RarestFindsDto(val items: List<RarestFindDto>)

/** Exact language-tagged local copy; the serialized fields match the existing offline shelf. */
@Serializable
data class RarestFindsCacheDto(val language: String, val fetchedAt: String, val result: RarestFindsDto)
