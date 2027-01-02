package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.TripStopFact
import org.springframework.stereotype.Service
import kotlinx.datetime.LocalDate
import java.util.UUID

/** A user's touched facts (`O(U)`), loaded by indexed SQL; never the full `geo_entity` graph. */
data class UserFootprintFacts(
    val flights: List<FlightSegmentFact>,
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val transitThresholdMinutes: Int,
    val achievements: List<AchievementVisitFact> = emptyList(),
    /** Loaded alongside the owned flight facts, not inferred from a scheduled diversion endpoint.
     * Null means the repository cannot vouch for the full set of unknown physical arrivals.
     */
    val unknownArrivalFlightIds: Set<String>? = null,
)

data class NonFlightFootprintFacts(
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val touchedAirportIds: Set<String>,
)

interface UserFootprintRepository {
    fun loadFacts(userId: UUID): UserFootprintFacts

    /** The flight landing reader has already supplied flights for analytics. */
    fun loadAnalyticsNonFlightFacts(userId: UUID): UserFootprintFacts = loadFacts(userId).copy(flights = emptyList())

    /** Same eligible facts, requiring a known physical endpoint for regional landing evidence. */
    fun loadRegionalFacts(userId: UUID): UserFootprintFacts = loadFacts(userId)

    fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?): NonFlightFootprintFacts

    /** Nodes for [entityIds] plus their 1–2 hop ancestors (city, territorial units). */
    fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode>

    /**
     * Only visits, direct and reviewed trip-stop places, and achievement confirmations whose own subject is in [entityIds] (no flights).
     * Candidate-scoped: it must not read the rest of the user's facts. Default filters [loadFacts]; JDBC narrows in SQL.
     */
    fun loadFactsAbout(userId: UUID, entityIds: Set<String>): UserFootprintFacts = loadFacts(userId).let { all ->
        all.copy(
            flights = emptyList(), stops = all.stops.filter { stop -> (stop.visitEntityId ?: stop.entityId) in entityIds },
            visits = all.visits.filter { it.entityId in entityIds },
            achievements = all.achievements.filter { it.parentAttractionId in entityIds },
        )
    }

    /** Labels for trip stops and visits by fact id; [SourceLabel.refId] is the trip id for a stop, the visit id for a visit. */
    fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel>

    /** Batch-resolves typed private source details strictly scoped to [userId] (TV-334). */
    fun describeEvidenceSources(
        userId: UUID,
        requests: Map<EvidenceSourceKind, Set<String>>,
        languageTag: String = "en",
    ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> = emptyMap()

    /** Batch-resolves localized entity names and types for provenance paths (TV-334). */
    fun describeEntities(
        entityIds: Set<String>,
        languageTag: String = "en",
    ): Map<String, DescribedEntity> = emptyMap()
}

data class FootprintProjection(val facts: UserFootprintFacts, val result: FootprintResult)

// Country-only readers need each authoritative fact and its date, not a separate
// graph walk or city/place provenance record for every repeated location.
internal data class GroupedCountryFacts(
    val representatives: UserFootprintFacts,
    val stopIds: Map<String, List<String>>,
    val visitIds: Map<String, List<String>>,
) {
    fun sourceIds(because: Because): List<String> = when (because.sourceKind) {
        EvidenceSourceKind.TRIP_STOP -> stopIds[because.sourceId]
        EvidenceSourceKind.DIRECT_VISIT -> visitIds[because.sourceId]
        else -> null
    } ?: listOf(because.sourceId)
}

internal fun UserFootprintFacts.groupedCountryFacts(): GroupedCountryFacts {
    val stopIds = mutableMapOf<String, List<String>>()
    val visitIds = mutableMapOf<String, List<String>>()
    val compactStops = stops.groupBy { Triple(it.entityId, it.selectedTerritorialUnitId, it.visitEntityId) }
        .values.map { group -> group.first().also { stopIds[it.id] = group.map(TripStopFact::id) } }
    val compactVisits = visits.groupBy { it.entityId to it.allSelectedTerritorialUnitIds }
        .values.map { group -> group.first().also { visitIds[it.id] = group.map(DirectVisitFact::id) } }
    // Actual nonflight source data is retained separately. Only geography is grouped;
    // source dates, permissions and counts must be evaluated for each real fact.
    return GroupedCountryFacts(copy(stops = compactStops, visits = compactVisits), stopIds, visitIds)
}

internal data class CountrySourceProjection(
    val facts: UserFootprintFacts,
    val result: FootprintResult,
    val groups: GroupedCountryFacts? = null,
    val nodes: Map<String, GeoNode> = emptyMap(),
) {
    fun sourceIds(because: Because): List<String> = groups?.sourceIds(because) ?: listOf(because.sourceId)
}


data class SourceLabel(val refId: String, val label: String, val isTrip: Boolean)

data class DescribedEntity(
    val entityId: String,
    val entityType: String,
    val name: String,
)

data class DescribedEvidenceSource(
    val sourceKind: EvidenceSourceKind,
    val sourceId: String,
    val title: String,
    val subtitle: String?,
    val authority: String,
    val precision: String,
    val occurredOn: String?,
    val endedOn: String?,
    val targetKind: String,
    val targetId: String,
    val targetEntityId: String? = null,
    val checklistSlug: String? = null,
)

/** One non-flight fact that makes a country count (flights keep their own landing explanation). */
data class CountrySource(val kind: BecauseKind, val factId: String, val occurredOn: LocalDate?)

/** Single-pass footprint projection exposing visited IDs alongside facts/result so callers avoid reloading history. */
data class CollectionVisitedProjection(
    val visited: Set<UUID>,
    val facts: UserFootprintFacts,
    val result: FootprintResult,
)

/** Read-time footprint projection (`RV-01`): nothing derived here is ever written back as a visit. */
@Service
class UserFootprintService(private val repository: UserFootprintRepository) {
    fun footprint(userId: UUID): FootprintResult = project(userId, presenceOnly = false)

    /** Sets use presence alone, so repeated facts at the same place need a single provenance path. */
    fun visitedEntityIds(userId: UUID): Set<UUID> = visitedIdsFrom(project(userId, presenceOnly = true))

    /** Single-pass load/evaluate for collection lists needing both general visited IDs and canonical country filtering. */
    fun collectionVisitedProjection(userId: UUID): CollectionVisitedProjection {
        val facts = repository.loadFacts(userId)
        val result = evaluate(userId, facts, presenceOnly = true)
        return CollectionVisitedProjection(visitedIdsFrom(result), facts, result)
    }

    private fun visitedIdsFrom(result: FootprintResult): Set<UUID> = buildSet {
        result.cities.keys.forEach { add(UUID.fromString(it)) }
        result.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
        result.places.keys.forEach { add(UUID.fromString(it)) }
        result.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
    }

    /**
     * Which of [candidates] (attractions or transport hubs) are in the footprint, from the facts about those places alone.
     * Exact for places, whose presence comes from their own visits, direct and reviewed trip-stop places and confirmations; never use it for cities or
     * countries, which also depend on propagation and flights. Cost is bounded by the candidates, not by the whole footprint.
     */
    fun presentAmong(userId: UUID, candidates: Collection<UUID>): Set<UUID> {
        if (candidates.isEmpty()) return emptySet()
        val ids = candidates.map { it.toString() }.toSet()
        val facts = repository.loadFactsAbout(userId, ids)
        val result = evaluate(userId, facts, presenceOnly = true)
        return result.places.keys.filter { it in ids }.map(UUID::fromString).toSet()
    }

    /** The loaded facts with their full (not presence-only) projection, for readers that need both (`TV-390`). */
    fun projection(userId: UUID): FootprintProjection {
        val facts = repository.loadFacts(userId)
        return projection(userId, facts)
    }

    fun analyticsProjection(userId: UUID): FootprintProjection = projection(userId, repository.loadAnalyticsNonFlightFacts(userId))

    internal fun countryAnalyticsProjection(userId: UUID, discoveryAirportIds: Set<String>? = null): CountrySourceProjection {
        val facts = repository.loadAnalyticsNonFlightFacts(userId)
        val groups = facts.groupedCountryFacts()
        val representative = groups.representatives
        if (discoveryAirportIds == null) return CountrySourceProjection(facts, projection(userId, representative).result, groups)
        // The lifetime atlas needs the same grouped graph plus actual airport endpoints.
        // Load it once; airports alone are not facts that can credit a country.
        val graph = nodes(userId, representative.stops, representative.visits, discoveryAirportIds)
        val result = FootprintPolicy.evaluate(representative.flights, representative.stops, representative.visits,
            graph, representative.transitThresholdMinutes, representative.achievements)
        return CountrySourceProjection(facts, result, groups, graph)
    }

    fun regionalProjection(userId: UUID): FootprintProjection = projection(userId, repository.loadRegionalFacts(userId))

    /** Re-evaluates supplied facts without reading or writing history; hypothetical scenarios use the same projection. */
    fun projection(userId: UUID, facts: UserFootprintFacts): FootprintProjection =
        FootprintProjection(facts, evaluate(userId, facts, presenceOnly = false))

    /** Loads only selected entities and their bounded ancestors for read-time hypotheticals. */
    fun nodesFor(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> =
        if (entityIds.isEmpty()) emptyMap() else repository.loadNodes(userId, entityIds)

    private fun project(userId: UUID, presenceOnly: Boolean): FootprintResult =
        evaluate(userId, repository.loadFacts(userId), presenceOnly)

    private fun evaluate(userId: UUID, facts: UserFootprintFacts, presenceOnly: Boolean): FootprintResult {
        val stops = if (presenceOnly) facts.stops.distinctBy { Triple(it.entityId, it.selectedTerritorialUnitId, it.visitEntityId) } else facts.stops
        val visits = if (presenceOnly) facts.visits.distinctBy { it.entityId to it.allSelectedTerritorialUnitIds } else facts.visits
        val achievements = if (presenceOnly) facts.achievements.distinctBy { it.parentAttractionId } else facts.achievements
        val airports = buildSet {
            facts.flights.filter { !it.contextOnly }.forEach { add(it.departureAirportId); add(it.arrivalAirportId) }
        }
        val nodes = nodes(userId, stops, visits, airports)
        return FootprintPolicy.evaluate(
            facts.flights, stops, visits, nodes, facts.transitThresholdMinutes, achievements
        )
    }

    private fun nodes(userId: UUID, stops: List<TripStopFact>, visits: List<DirectVisitFact>, airports: Set<String>): Map<String, GeoNode> {
        val touched = buildSet {
            addAll(airports)
            stops.forEach { add(it.entityId); it.selectedTerritorialUnitId?.let(::add); it.visitEntityId?.let(::add) }
            visits.forEach { add(it.entityId); addAll(it.allSelectedTerritorialUnitIds) }
        }
        return if (touched.isEmpty()) emptyMap() else repository.loadNodes(userId, touched)
    }

    /**
     * Trips and visits (never flights, which the flight landing rule explains) behind each counted country, keyed by country id.
     * One entry per fact, so several stops of one trip in a country each count as a separate fact.
     */
    fun nonFlightSources(userId: UUID): Map<String, List<CountrySource>> {
        val facts = repository.loadNonFlightFacts(userId, airportIds = null)
        // Keep all the same graph roots so the ancestors available to these facts match the full projection.
        val nodes = nodes(userId, facts.stops, facts.visits, facts.touchedAirportIds)
        val result = FootprintPolicy.evaluate(emptyList(), facts.stops, facts.visits, nodes)
        return result.countedCountries.associateWith { id ->
            result.territorialUnits.getValue(id)
                .distinctBy { it.sourceId }.map { CountrySource(it.kind, it.sourceId, it.occurredOn) }
        }
    }

    /** Overview only needs which dates contributed. Resolve each distinct place and country-side selection once. */
    fun nonFlightCountryDates(userId: UUID, airportIds: Set<String>): Map<String, List<LocalDate?>> {
        val facts = repository.loadNonFlightFacts(userId, airportIds)
        val datesBySource = mutableMapOf<String, List<Pair<String, LocalDate?>>>()
        val stops = facts.stops.groupBy { Triple(it.entityId, it.selectedTerritorialUnitId, it.visitEntityId) }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "stop:$index")
            datesBySource[representative.id] = group.map { it.id to it.occurredOn }
            representative
        }
        val visits = facts.visits.groupBy { it.entityId to it.allSelectedTerritorialUnitIds }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "visit:$index")
            datesBySource[representative.id] = group.map { it.id to it.occurredOn }
            representative
        }
        val nodes = nodes(userId, stops, visits, airportIds)
        val result = FootprintPolicy.evaluate(emptyList(), stops, visits, nodes)
        return result.countedCountries.associateWith { country ->
            val seen = mutableSetOf<String>()
            buildList {
                result.territorialUnits.getValue(country).forEach { because ->
                    datesBySource.getValue(because.sourceId).forEach { (factId, date) ->
                        if (seen.add(factId)) add(date)
                    }
                }
            }
        }
    }

    fun labels(userId: UUID, sources: Collection<CountrySource>): Map<String, SourceLabel> =
        if (sources.isEmpty()) emptyMap() else repository.describeSources(userId, sources.map { it.factId }.toSet())

    fun describeEvidenceSources(
        userId: UUID,
        requests: Map<EvidenceSourceKind, Set<String>>,
        languageTag: String = "en",
    ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> {
        val nonEmpty = requests.filterValues { it.isNotEmpty() }
        return if (nonEmpty.isEmpty()) emptyMap() else repository.describeEvidenceSources(userId, nonEmpty, languageTag)
    }

    fun describeEntities(entityIds: Set<String>, languageTag: String = "en"): Map<String, DescribedEntity> =
        if (entityIds.isEmpty()) emptyMap() else repository.describeEntities(entityIds, languageTag)
}
