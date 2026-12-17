package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier

/** A visited country as the user counts them; unknown facts stay null (Tier E). */
data class WrappedCountry(
    val name: String,
    /** ISO date of the most recent visit. */
    val lastVisitedOn: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    /** Catalogue estimate of tourist arrivals a year. */
    val annualVisitors: Long? = null,
    /** Catalogue estimate of the population. */
    val population: Long? = null,
    /** A dependent territory rather than a country. */
    val dependent: Boolean = false,
    /** Public catalogue identity, never inferred from a localized name. */
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    val flagEmoji: String? = null,
)

/** One recorded visit to a landmark or sight. [year] and [month] are null when the visit has no (or only a coarse) date. */
data class WrappedPlace(
    val id: String,
    val name: String,
    val year: Int? = null,
    val month: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    /** Internal rarity; only used to choose which places are "hidden gems", never printed. */
    val tier: RarityTier? = null,
    /** The recorded interval; null when the visit has no usable date, so a range deck never counts it. */
    val span: WrappedSpan? = null
)

/** A sight of the curated top list. [rank] is its place in that list (1 = first). */
data class WrappedSight(
    val name: String,
    val country: String?,
    val rank: Int,
    val visited: Boolean,
    val elevationMeters: Int? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val tier: RarityTier? = null
)

/** A road, rail or sea trip. [mode] is a travel mode code (CAR, TRAIN, ...). */
data class WrappedTrip(
    val title: String?,
    val mode: String,
    val year: Int? = null,
    val month: Int? = null,
    val days: Int? = null,
    val distanceKm: Double? = null,
    val countries: List<String> = emptyList(),
    /** Countries this trip reached for the first time in the whole history. */
    val firstTimeCountries: Int = 0,
    /** The recorded start..end days; null when unknown. */
    val span: WrappedSpan? = null
)

/** Explorer points split by where they came from. */
data class WrappedScore(val places: Int, val trophies: Int, val total: Int)
