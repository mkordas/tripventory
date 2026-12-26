package io.tripventory.compose.wrapped

import io.tripventory.compose.FlightReferenceNames
import io.tripventory.compose.countries.CountryCategorySelection
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.wrapped.AtlasRingDomain
import io.tripventory.shared.domain.wrapped.AtlasRings
import io.tripventory.shared.domain.wrapped.WrappedInput

/** Preserve the catalogue records while projecting the counters. Names and IATA codes are not unique. */
internal class WorldmarkPlaces {
    val countries = mutableListOf<CountryItemDto>()
    val airports = mutableListOf<AirportSnapshotEntryDto>()
    val missingAirports = mutableMapOf<String, String>()
    val sights = mutableListOf<SightCatalogItemDto>()
}

private fun overviewEntity(id: String) = AppRoute.EntityCard(id, overviewRoot = id)

internal data class WorldmarkMember(
    val name: String, val code: String? = null, val context: String? = null, val route: AppRoute? = null
)

/** Keep the four counters and their drill-downs on the same account-scoped read. */
internal class WorldmarkSnapshot(private val input: WrappedInput, private val places: WorldmarkPlaces) {
    val rings = AtlasRings.of(input).filterNot { it.domain == AtlasRingDomain.SETS }

    private val recorded = AtlasRings.recordedTypes(input)
    val unlistedTypes = input.aircraftCatalogue?.takeIf { it.isNotEmpty() }?.let { recorded - it }.orEmpty()

    val categories = CountryCategorySelection(input.motionCoverage.countryDefinition?.categories.orEmpty())
    val visitedKeys = places.countries.mapTo(mutableSetOf()) { it.mapKey }

    fun members(domain: AtlasRingDomain, aircraftLabels: Map<String, String>): List<WorldmarkMember> =
        when (domain) {
            AtlasRingDomain.COUNTRIES -> places.countries.map {
                WorldmarkMember(it.name, route = AppRoute.CountryProfile(it.mapKey))
            }
            AtlasRingDomain.AIRPORTS -> places.airports.map {
                WorldmarkMember(it.name, it.iataCode.takeIf(String::isNotBlank),
                    listOfNotNull(it.cityName, it.countryName).distinct().joinToString(", ").ifBlank { null },
                    overviewEntity(it.geoEntityId))
            } + places.missingAirports.map { (id, name) ->
                WorldmarkMember(name, route = overviewEntity(id))
            }
            AtlasRingDomain.PLACES -> places.sights.map {
                WorldmarkMember(it.name, context = it.countryName, route = overviewEntity(it.geoEntityId))
            }
            AtlasRingDomain.AIRCRAFT -> (recorded - unlistedTypes).map { code ->
                val label = aircraftLabels[code] ?: FlightReferenceNames.icaoName(code) ?: FlightReferenceNames.aircraftName(code)
                WorldmarkMember(label ?: code, code.takeIf { label != null && label != code })
            }
            AtlasRingDomain.SETS -> emptyList()
        }.sortedBy { it.name.lowercase() }
}
