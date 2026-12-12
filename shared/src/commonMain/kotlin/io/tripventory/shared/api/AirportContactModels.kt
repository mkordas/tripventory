package io.tripventory.shared.api

import kotlinx.serialization.Serializable

/** Client contract of `GET /api/v1/countries/airport-contacts` (`TV-340`). Names match the backend JSON. */
@Serializable
data class AirportContactPageDto(
    val items: List<AirportContactCountryDto>,
    val page: Int,
    val size: Int,
    val totalCount: Int,
    val unresolved: AirportContactUnresolvedDto,
)

@Serializable
data class AirportContactCountryDto(
    val unitId: String,
    val name: String,
    val isoAlpha2: String? = null,
    val departures: Int,
    val transitLandings: Int,
    val stayLandings: Int,
    val earliestOn: String,
    val latestOn: String,
    val airports: List<AirportContactAirportDto>,
    val links: List<AirportContactLinkDto>,
)

@Serializable
data class AirportContactAirportDto(
    val iata: String,
    val departures: Int,
    val transitLandings: Int,
    val stayLandings: Int,
)

@Serializable
data class AirportContactLinkDto(
    val flightId: String,
    val flightNumber: String,
    val onDate: String,
)

@Serializable
data class AirportContactUnresolvedDto(
    val contacts: Int,
    val links: List<AirportContactLinkDto>,
)
