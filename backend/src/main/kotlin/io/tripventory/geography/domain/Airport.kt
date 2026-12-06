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
    val passengersYear: Int? = null
) {
    init {
        require(iataCode == null || iataCode.matches(Regex("[A-Z0-9]{3}")))
        require(icaoCode == null || icaoCode.matches(Regex("[A-Z0-9]{4}")))
        require(latitude == null || latitude in -90.0..90.0)
        require(longitude == null || longitude in -180.0..180.0)
    }
}
