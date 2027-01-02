package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/**
 * One counted country of the Travel Fingerprint. The list order is the order of discovery.
 *
 * @property firstFrom earliest day on which the first recorded visit can have started, ISO `yyyy-MM-dd`; null without a date.
 * @property firstUntil latest such day. Equal to [firstFrom] when the day is known, the end of the month or year when only
 *   that is known.
 * @property orderCertain the records prove this place in the order. Otherwise the place is a stable convention.
 * @property earlierPossible another counted visit has no usable date, so the real first one can be earlier.
 * @property milestone number of territories in the Achievement ladder that this country completed, at the steps of that ladder.
 */
@Serializable
data class TravelFingerprintCountryDto(
    val geoEntityId: String,
    val name: String,
    val mapKey: String? = null,
    val isoAlpha2: String? = null,
    val isoAlpha3: String? = null,
    val flagEmoji: String? = null,
    val flagAssetKey: String? = null,
    val continent: String? = null,
    val firstFrom: String? = null,
    val firstUntil: String? = null,
    val orderCertain: Boolean = false,
    val earlierPossible: Boolean = false,
    val visits: Int = 1,
    val visitsAtLeast: Boolean = false,
    val milestone: Int? = null,
)

/**
 * Every country counted in the all-time Overview, once, in order of discovery.
 *
 * @property countingVersion changes when the traveller's counting choices change. Countries that appear or disappear
 *   together with it are a different way of counting, not a journey.
 */
@Serializable
data class TravelFingerprintDto(
    val countries: List<TravelFingerprintCountryDto> = emptyList(),
    val countingVersion: String = "",
)


/** Persisted private fingerprint response, replaced durably before any authoritative refusal clears. */
@Serializable
data class TravelFingerprintCacheDto(val fetchedAt: String, val result: TravelFingerprintDto)
