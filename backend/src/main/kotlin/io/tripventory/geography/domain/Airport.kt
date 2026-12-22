package io.tripventory.geography.domain

import java.util.UUID

data class Airport(
    val geoEntityId: UUID,
    val iataCode: String?,
    val icaoCode: String?,
    val name: String,
    val cityName: String?,
    val countryName: String?,
    val latitude: Double?,
    val longitude: Double?,
    val lifecycleStatus: String,
    val timeZoneId: String? = null,
    val sourceIdent: String? = null,
    val websiteUrl: String? = null,
    val wikipediaUrl: String? = null,
    val annualPassengers: Long? = null,
    val passengersYear: Int? = null,
    /** Rarity v2 inputs (TV-220 facets); null means unknown. */
    val scheduledService: Boolean? = null,
    val elevationMeters: Int? = null,
    val shortestCommercialRunwayMeters: Int? = null,
    val unusualSurfaceCode: String? = null,
    val within150kmMajorHub: Boolean? = null,
    val specialApproachCode: String? = null,
    val vaultedHistoricTier: String? = null,
    val countryFlag: AirportCountryFlag? = null,
    val passengersSource: String? = null,
    /** FAA-style boardings, a different metric from total passengers (TV-1011). Never shown as passengers. */
    val annualEnplanements: Long? = null,
    val enplanementsYear: Int? = null,
    val enplanementsSource: String? = null
) {
    init {
        require(iataCode == null || iataCode.matches(Regex("[A-Z0-9]{3}")))
        require(icaoCode == null || icaoCode.matches(Regex("[A-Z0-9]{4}")))
        require(latitude == null || latitude in -90.0..90.0)
        require(longitude == null || longitude in -180.0..180.0)
    }
}

/** The canonical display territory, independent of user country-counting settings. */
data class AirportCountryFlag(
    val geoEntityId: UUID,
    val name: String,
    val mapKey: String,
    val isoAlpha2: String?,
    val flagAssetKey: String?
)
