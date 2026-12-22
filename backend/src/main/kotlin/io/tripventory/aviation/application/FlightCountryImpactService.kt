package io.tripventory.aviation.application

import io.tripventory.common.ConflictException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.FlightLanding
import org.springframework.stereotype.Service
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import java.util.UUID

/** Why a country counts: the landings that reach the transit limit. A country without flights counts through trips or manual marks. */
data class CountryFlightReasons(
    val countryId: UUID,
    val flights: List<FlightLanding>,
    val otherSources: Boolean
)

data class ImpactCountry(
    val countryId: UUID,
    val name: String,
    val isoAlpha2: String?,
    /** For a lost country: the landings that stop counting, so the user can see (and override) each one. */
    val causes: List<FlightLanding> = emptyList()
)

data class FlightCountryImpact(
    val transitThresholdMinutes: Int,
    val gained: List<ImpactCountry>,
    val lost: List<ImpactCountry>,
    /** How long the stay after the new landing lasts, when an onward flight follows; null when none does. */
    val newFlightStayMinutes: Long?,
    /** null while the flight is only planned (a planned flight counts nothing until it is completed). */
    val newFlightCounted: Boolean?,
    val newFlightCountryName: String?,
    /** Set instead of the lists when the flight could not be added (an overlap, bad times): the same reason the add would give. */
    val problem: String? = null
)

/**
 * Explains and previews country counting for flights. The preview adds the flight inside a transaction that is always
 * rolled back, so it uses exactly the same rules, overlap checks and data as the real add and changes nothing.
 */
@Service
class FlightCountryImpactService(
    private val countries: CountryCatalogService,
    private val manualFlights: ManualFlightService,
    transactionManager: PlatformTransactionManager
) {
    private val transaction = TransactionTemplate(transactionManager)

    fun reasons(userId: UUID, acceptLanguage: String?): List<CountryFlightReasons> {
        val (progress, landings) = countries.progressWithLandings(userId, acceptLanguage)
        val visited = progress.countries.filter { it.visited }.map { it.geoEntityId }
        val counted = landings.filter { it.counted }
            .flatMap { landing -> landing.countryEntityIds.map { it to landing } }.groupBy({ it.first }, { it.second })
        return visited.map { id -> counted[id].orEmpty().let { CountryFlightReasons(id, it, otherSources = it.isEmpty()) } }
    }

    /** The landing of one completed flight with its stay and whether it counts; null for a flight that has not landed (planned, cancelled). */
    fun landing(userId: UUID, flightId: UUID): FlightLanding? = countries.flightLandings(userId).firstOrNull { it.flightId == flightId }

    fun preview(userId: UUID, command: ManualFlightCommand, acceptLanguage: String?): FlightCountryImpact {
        val (beforeProgress, beforeLandingRows) = countries.progressWithLandings(userId, acceptLanguage)
        val threshold = beforeProgress.transitThresholdMinutes
        val beforeItems = beforeProgress.countries.filter { it.visited }.associateBy { it.geoEntityId }
        val beforeVisited = beforeItems.keys
        val beforeLandings = beforeLandingRows.associateBy { it.flightId }
        return transaction.execute { status ->
            status.setRollbackOnly()
            val created = try {
                manualFlights.create(userId, command.copy(clientMutationId = UUID.randomUUID()))
            } catch (error: IllegalArgumentException) {
                return@execute rejected(threshold, error.message)
            } catch (error: ConflictException) {
                return@execute rejected(threshold, error.message)
            }
            val (afterProgress, afterLandingRows) = countries.progressWithLandings(userId, acceptLanguage)
            val afterVisited = afterProgress.countries.filter { it.visited }.associateBy { it.geoEntityId }
            val afterLandings = buildMap {
                // Preserve the first-match policy of the former list searches.
                afterLandingRows.forEach { row -> if (!containsKey(row.flightId)) put(row.flightId, row) }
            }
            val newLanding = afterLandings[created.id]

            val gained = afterVisited.filterKeys { it !in beforeVisited }.values
                .map { ImpactCountry(it.geoEntityId, it.name, it.isoAlpha2) }
            val lostIds = beforeVisited - afterVisited.keys
            val lost = lostIds.map { id ->
                // The cause is reported with its after-state stay: that is the shortened stay the user needs to see.
                val causes = beforeLandings.values.filter { before ->
                    id in before.countryEntityIds && before.counted &&
                        afterLandings[before.flightId]?.counted != true
                }.map { before -> afterLandings[before.flightId] ?: before }
                ImpactCountry(id, beforeItems[id]?.name ?: causes.firstOrNull()?.countryName.orEmpty(), beforeItems[id]?.isoAlpha2, causes)
            }
            FlightCountryImpact(
                transitThresholdMinutes = threshold,
                gained = gained,
                lost = lost,
                newFlightStayMinutes = newLanding?.stayMinutes,
                newFlightCounted = newLanding?.counted,
                newFlightCountryName = newLanding?.countryName
            )
        }
    }

    private fun rejected(threshold: Int, message: String?) = FlightCountryImpact(
        threshold, emptyList(), emptyList(), newFlightStayMinutes = null, newFlightCounted = null, newFlightCountryName = null, problem = message
    )
}
