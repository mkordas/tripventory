package io.tripventory.geography.application

import io.tripventory.common.NotFoundException
import io.tripventory.geography.domain.Airport
import io.tripventory.shared.offline.airports.AirportIataAliases
import org.springframework.stereotype.Service

interface AirportCatalog {
    fun findByIataCode(iataCode: String): Airport?
    fun search(query: String, limit: Int, languageTag: String = "en"): List<Airport>

    /** Every airport with a current IATA code (the possible flight endpoints), in a stable order, with language-neutral canonical names. */
    fun listIataAirports(): List<Airport> =
        throw UnsupportedOperationException("This catalogue does not support full IATA listing")

    /** IATA airports (as in [listIataAirports]) with these canonical IDs only; other IDs are skipped. Override with an indexed lookup: the default scans the listing. */
    fun findByIds(ids: Set<java.util.UUID>): List<Airport> = listIataAirports().filter { it.geoEntityId in ids }

    /** Touched collectible candidates, including historic airports whose IATA code has been retired. */
    fun findForRarity(ids: Set<java.util.UUID>, languageTag: String = "en"): List<Airport> = findByIds(ids)

    fun searchIata(query: String, limit: Int, languageTag: String = "en"): List<Airport> =
        search(query, limit, languageTag).filter { !it.iataCode.isNullOrBlank() }

    fun findByIdentifier(identifier: String, languageTag: String = "en"): Airport? =
        search(identifier, 20, languageTag).firstOrNull {
            it.iataCode?.equals(identifier, true) == true ||
                it.icaoCode?.equals(identifier, true) == true ||
                it.sourceIdent?.equals(identifier, true) == true
        }
}

@Service
class AirportCatalogService(private val catalog: AirportCatalog) {
    fun requireByIataCode(value: String): Airport {
        val code = value.trim().uppercase()
        require(code.matches(Regex("[A-Z0-9]{3}"))) { "Airport code must be a three-character IATA code" }
        return (if (AirportIataAliases.target(code) != null) aliasAirport(code, "en") else catalog.findByIataCode(code))
            ?: throw NotFoundException("Airport $code was not found in the Tripventory catalogue")
    }

    fun requireByIdentifier(value: String, languageTag: String = "en"): Airport {
        val identifier = value.trim().uppercase()
        require(identifier.matches(Regex("[A-Z0-9_-]{2,16}"))) { "Airport identifier must be an IATA, ICAO or OurAirports code" }
        return (if (AirportIataAliases.target(identifier) != null) aliasAirport(identifier, languageTag) else catalog.findByIdentifier(identifier, languageTag))
            ?: throw NotFoundException("Airport $identifier was not found in the Tripventory catalogue")
    }

    fun search(query: String, limit: Int = 20, languageTag: String = "en"): List<Airport> {
        require(query.isNotBlank()) { "Airport search query must not be blank" }
        require(limit in 1..100) { "Limit must be between 1 and 100" }
        val normalized = query.trim().uppercase()
        if (AirportIataAliases.target(normalized) != null) return listOfNotNull(aliasAirport(normalized, languageTag))
        return catalog.search(query.trim(), limit, languageTag)
    }

    fun searchIataAirports(query: String, limit: Int = 12, languageTag: String = "en"): List<Airport> {
        require(query.isNotBlank()) { "Airport search query must not be blank" }
        require(limit in 1..100) { "Limit must be between 1 and 100" }
        val normalized = query.trim().uppercase()
        if (AirportIataAliases.target(normalized) != null) return listOfNotNull(aliasAirport(normalized, languageTag))
        return catalog.searchIata(query.trim(), limit, languageTag)
    }

    private fun aliasAirport(code: String, languageTag: String): Airport? {
        val target = AirportIataAliases.target(code) ?: return null
        val airport = catalog.findByIdentifier(target.icao, languageTag) ?: return null
        if (!target.matches(airport.iataCode, airport.icaoCode, airport.lifecycleStatus)) return null
        // An unexpected current holder is evidence of a conflicting identity. Fail closed.
        val holder = catalog.findByIataCode(code)
        return airport.takeIf { holder == null || holder.geoEntityId == airport.geoEntityId }
    }
}
