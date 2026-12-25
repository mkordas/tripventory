package io.tripventory.compose.wrapped

import io.tripventory.compose.FlightReferenceNames
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.SightCatalogItemDto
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

internal sealed interface WorldmarkPlace {
    data class Country(val item: CountryItemDto) : WorldmarkPlace
    data class Airport(val item: AirportSnapshotEntryDto) : WorldmarkPlace
    data class Sight(val item: SightCatalogItemDto) : WorldmarkPlace
    data class MissingAirport(val id: String) : WorldmarkPlace
}

internal data class WorldmarkMember(
    val name: String, val code: String? = null, val context: String? = null, val place: WorldmarkPlace? = null
)

/** Keep the four counters and their drill-downs on the same account-scoped read. */
internal class WorldmarkSnapshot(private val input: WrappedInput, private val places: WorldmarkPlaces) {
    val rings = AtlasRings.of(input).filterNot { it.domain == AtlasRingDomain.SETS }

    fun members(domain: AtlasRingDomain, aircraftLabels: Map<String, String>): List<WorldmarkMember> =
        when (domain) {
            AtlasRingDomain.COUNTRIES -> places.countries.map {
                WorldmarkMember(it.name, place = WorldmarkPlace.Country(it))
            }
            AtlasRingDomain.AIRPORTS -> places.airports.map {
                WorldmarkMember(it.name, it.iataCode.takeIf(String::isNotBlank),
                    listOfNotNull(it.cityName, it.countryName).distinct().joinToString(", ").ifBlank { null },
                    WorldmarkPlace.Airport(it))
            } + places.missingAirports.map { (id, name) ->
                WorldmarkMember(name, place = WorldmarkPlace.MissingAirport(id))
            }
            AtlasRingDomain.PLACES -> places.sights.map {
                WorldmarkMember(it.name, context = it.countryName, place = WorldmarkPlace.Sight(it))
            }
            AtlasRingDomain.AIRCRAFT -> input.flights.mapNotNull { it.aircraftType }.distinct().map { code ->
                val label = aircraftLabels[code] ?: FlightReferenceNames.aircraftName(code)
                WorldmarkMember(label ?: code, code.takeIf { label != null && label != code })
            }
            AtlasRingDomain.SETS -> emptyList()
        }.sortedBy { it.name.lowercase() }
}
