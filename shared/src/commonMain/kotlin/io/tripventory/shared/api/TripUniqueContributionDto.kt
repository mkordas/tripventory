package io.tripventory.shared.api

import kotlinx.serialization.Serializable

@Serializable
data class TripUniqueContributionDto(
    val tripId: String,
    val countries: List<TripUniqueItemDto> = emptyList(),
    val cities: List<TripUniqueItemDto> = emptyList(),
)

@Serializable
data class TripUniqueItemDto(
    val entityId: String,
    val name: String,
    val stopId: String,
    val stopName: String,
)
