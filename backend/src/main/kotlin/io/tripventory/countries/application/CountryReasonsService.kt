package io.tripventory.countries.application

import io.tripventory.footprint.application.UserFootprintService
import org.springframework.stereotype.Service
import java.util.UUID

data class CountryTripReason(val tripId: String, val title: String, val occurredOn: String?)
data class CountryVisitReason(val visitId: String, val placeName: String, val occurredOn: String?)

/** Every source behind a visited country: counted flight landings, road trips and direct visits. Nothing here is stored (`RV-01`). */
data class CountryReasons(
    val countryId: UUID,
    val flights: List<FlightLanding>,
    val trips: List<CountryTripReason>,
    val visits: List<CountryVisitReason>,
    /** True when none of the sources above explain the country (for example a by-hand mark). */
    val otherSources: Boolean
)

@Service
class CountryReasonsService(
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService
) {
    fun reasons(userId: UUID, acceptLanguage: String?): List<CountryReasons> {
        val sources = footprint.nonFlightSources(userId)
        val labels = footprint.labels(userId, sources.values.flatten())
        val (progress, landings) = countries.progressWithLandings(userId, acceptLanguage)
        val flights = landings.filter { it.counted }
            .flatMap { landing -> landing.countryEntityIds.map { it to landing } }.groupBy({ it.first }, { it.second })
        return progress.countries
            .filter { it.visited }
            .map { country ->
                val facts = sources[country.geoEntityId.toString()].orEmpty().mapNotNull { src -> labels[src.factId]?.let { src to it } }
                val trips = facts.filter { it.second.isTrip }.groupBy { it.second.refId }.map { (tripId, entries) ->
                    CountryTripReason(tripId, entries.first().second.label, entries.mapNotNull { it.first.occurredOn }.minOrNull()?.toString())
                }.sortedWith(compareBy({ it.occurredOn ?: "9999" }, { it.title }, { it.tripId }))
                val visits = facts.filter { !it.second.isTrip }.map { (src, label) ->
                    CountryVisitReason(label.refId, label.label, src.occurredOn?.toString())
                }.sortedWith(compareBy({ it.occurredOn ?: "9999" }, { it.placeName }, { it.visitId }))
                val landings = flights[country.geoEntityId].orEmpty()
                CountryReasons(country.geoEntityId, landings, trips, visits, otherSources = landings.isEmpty() && trips.isEmpty() && visits.isEmpty())
            }
    }
}
