package io.tripventory.footprint.application

import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.BecauseKind
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.mappamundi.MappaEpisode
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
)

data class NonFlightFootprintFacts(
    val stops: List<TripStopFact>,
    val visits: List<DirectVisitFact>,
    val touchedAirportIds: Set<String>,
)

data class OverviewPresence(
    val dates: Map<String, List<LocalDate?>>,
    val episodes: Map<String, List<MappaEpisode>>,
    val discoveries: Map<String, Set<String>>,
)

interface UserFootprintRepository {
    fun loadFacts(userId: UUID): UserFootprintFacts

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

/** Read-time footprint projection (`RV-01`): nothing derived here is ever written back as a visit. */
@Service
class UserFootprintService(private val repository: UserFootprintRepository) {
    fun footprint(userId: UUID): FootprintResult = project(userId, presenceOnly = false)

    /** Sets use presence alone, so repeated facts at the same place need a single provenance path. */
    fun visitedEntityIds(userId: UUID): Set<UUID> {
        val result = project(userId, presenceOnly = true)
        return buildSet {
            result.cities.keys.forEach { add(UUID.fromString(it)) }
            result.territorialUnits.keys.forEach { add(UUID.fromString(it)) }
            result.places.keys.forEach { add(UUID.fromString(it)) }
            result.airports.values.filter { it.states.isNotEmpty() }.forEach { add(UUID.fromString(it.airportId)) }
        }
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

    fun nonFlightCountryDates(userId: UUID, airportIds: Set<String>): Map<String, List<LocalDate?>> =
        overviewPresence(userId, airportIds, lifetime = false).dates

    /** Resolve each distinct place and explicit side once, then expand its original source ids (TV-390). */
    fun overviewPresence(userId: UUID, airportIds: Set<String>, lifetime: Boolean): OverviewPresence {
        val facts = repository.loadNonFlightFacts(userId, airportIds)
        data class Occurrence(val id: String, val date: LocalDate?, val episode: MappaEpisode?)
        val datesBySource = mutableMapOf<String, List<Occurrence>>()
        val stops = facts.stops.groupBy { Triple(it.entityId, it.selectedTerritorialUnitId, it.visitEntityId) }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "stop:$index")
            datesBySource[representative.id] = group.map {
                val year = (it.arrivalOn ?: it.departureOn)?.year
                Occurrence(it.id, it.occurredOn, if (lifetime) MappaEpisode(year, it.arrivalOn, it.departureOn) else null)
            }
            representative
        }
        val visits = facts.visits.groupBy { it.entityId to it.allSelectedTerritorialUnitIds }.values.mapIndexed { index, group ->
            val representative = group.first().copy(id = "visit:$index")
            datesBySource[representative.id] = group.map {
                Occurrence(it.id, it.occurredOn, if (lifetime) MappaEpisode(it.occurredOn?.year, it.occurredOn, it.knownThrough) else null)
            }
            representative
        }
        val nodes = nodes(userId, stops, visits, airportIds)
        val result = FootprintPolicy.evaluate(emptyList(), stops, visits, nodes)
        val discoveries = mutableMapOf<String, MutableSet<String>>()
        val episodes = mutableMapOf<String, MutableList<MappaEpisode>>()
        if (lifetime) {
            // Endpoints and ground visits are discoveries only. They never add a country to the result.
            for (airport in airportIds + result.airports.keys) {
                val unit = nodes[airport]?.territorialUnitIds?.singleOrNull() ?: continue
                discoveries.getOrPut(unit) { mutableSetOf() }.add(airport)
                nodes[unit]?.territorialUnitIds?.forEach { parent ->
                    discoveries.getOrPut(parent) { mutableSetOf() }.add(airport)
                }
            }
        }
        val dates = result.countedCountries.associateWith { country ->
            val seen = mutableSetOf<String>()
            buildList {
                result.territorialUnits.getValue(country).forEach { because ->
                    if (lifetime) {
                        val entity = because.path.first()
                        val found = discoveries.getOrPut(country) { mutableSetOf() }
                        if (entity in result.cities || entity in result.places) found.add(entity)
                        nodes[entity]?.withinCityId?.takeIf { it in result.cities }?.let(found::add)
                    }
                    datesBySource.getValue(because.sourceId).forEach { (factId, date, episode) ->
                        if (seen.add(factId)) {
                            add(date)
                            if (episode != null) episodes.getOrPut(country) { mutableListOf() }.add(episode)
                        }
                    }
                }
            }
        }
        return OverviewPresence(dates, episodes, discoveries)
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
