package io.tripventory.countries.application

import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.CountrySourceProjection
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.footprint.application.stopFactDate
import io.tripventory.footprint.application.visitFactDate
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.shared.mappamundi.MappaEpisode
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

internal data class CountryOverviewEvidence(
    val evidence: List<AnalyticsEvidence>,
    val episodes: Map<String, List<MappaEpisode>> = emptyMap(),
    val discoveries: Map<String, Set<String>> = emptyMap(),
)

/** Shared country credit read: exact footprint paths and the canonical landing decision, not a second visit model. */
@Component
class CountryEvidenceReader(private val footprint: UserFootprintService, private val jdbc: JdbcTemplate) {
    fun read(
        userId: UUID,
        options: CountryCountingOptions,
        landings: List<FlightLanding>,
        projection: FootprintProjection? = null,
    ): List<AnalyticsEvidence> = readSources(options, landings,
        projection?.let { CountrySourceProjection(it.facts, it.result) }
            ?: footprint.countryAnalyticsProjection(userId))

    /** Reuse one grouped non-flight graph for the country, city and sight projections. */
    internal fun readSources(
        options: CountryCountingOptions,
        landings: List<FlightLanding>,
        sources: CountrySourceProjection,
        presenceOnly: Boolean = false,
    ): List<AnalyticsEvidence> = readProjection(options, landings, sources, null, emptyMap(), presenceOnly).evidence

    internal fun readOverview(
        userId: UUID,
        options: CountryCountingOptions,
        landings: List<FlightLanding>,
        discoveryAirportIds: Set<String>?,
        knownStayEnds: Map<UUID, java.time.LocalDate>,
    ): CountryOverviewEvidence = readProjection(options, landings,
        footprint.countryAnalyticsProjection(userId, discoveryAirportIds), discoveryAirportIds, knownStayEnds)

    private fun readProjection(
        options: CountryCountingOptions,
        landings: List<FlightLanding>,
        sources: CountrySourceProjection,
        discoveryAirportIds: Set<String>?,
        knownStayEnds: Map<UUID, java.time.LocalDate>,
        presenceOnly: Boolean = false,
    ): CountryOverviewEvidence {
        val discoveries = if (discoveryAirportIds == null) null else mutableMapOf<String, MutableSet<String>>()
        val visits = sources.facts.visits.associateBy { it.id }
        val stops = sources.facts.stops.associateBy { it.id }
        val achievements = sources.facts.achievements.associateBy { it.id }
        val units = sources.result.territorialUnits
        // The footprint deliberately keeps its graph general. Country counting still applies
        // the existing sovereign-overseas switch to territorial ancestry, not to the named place.
        val nonFlightReasons = units.values.asSequence().flatten().filter { it.sourceKind != EvidenceSourceKind.FLIGHT }
        val needsEdges = !presenceOnly || nonFlightReasons.any { because ->
            val origin = because.path.firstOrNull()
            val start = if (origin != null && origin in units) 0 else 1
            start < because.path.lastIndex
        }
        val graphTerritories = sources.nodes.values.filter { it.type == GeoType.TERRITORIAL_UNIT }.map { it.id }
        val ancestorIds = if (needsEdges) (units.keys + graphTerritories).map(UUID::fromString).toTypedArray() else emptyArray()
        val allowedEdges = if (ancestorIds.isEmpty()) emptySet() else jdbc.query(
            """SELECT child_geo_entity_id, parent_geo_entity_id FROM geo_entity_relationship
                WHERE child_geo_entity_id = ANY(?::uuid[]) AND parent_geo_entity_id = ANY(?::uuid[])
                  AND relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                  AND (source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ?)""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getString(2) }, ancestorIds, ancestorIds, options.countIntegralOverseasInSovereign,
        ).toSet()
        val westernSahara = if (options.countWesternSaharaCityVisits || (presenceOnly && nonFlightReasons.none {
                val origin = it.path.firstOrNull()
                origin != null && origin in sources.result.cities
            })) emptySet() else jdbc.query(
            "SELECT geo_entity_id FROM territorial_unit_detail WHERE iso_3166_1_alpha2 = 'EH'",
            { rs, _ -> rs.getString(1) },
        ).toSet()
        // Each identical geography path has the same allowed ancestry; fact dates and IDs remain distinct.
        val allowedPaths = mutableMapOf<List<String>, Boolean>()
        val events = buildList<AnalyticsEvidence> {
            units.forEach countryLoop@ { (id, reasons) ->
                reasons.forEach reasonLoop@ { because ->
                    if (because.sourceKind == EvidenceSourceKind.FLIGHT) return@reasonLoop
                    val origin = because.path.firstOrNull() ?: return@reasonLoop
                    val directTerritory = origin in units
                    if (id in westernSahara && origin in sources.result.cities) return@reasonLoop
                    // First hop is the actual FootprintPolicy country attribution (including
                    // explicit sides and inherited city location); subsequent territory hops
                    // must obey the same relation types/overseas setting as Countries.
                    if (!allowedPaths.getOrPut(because.path) {
                            val start = if (directTerritory) 0 else 1
                            (start until because.path.lastIndex).all { index ->
                                (because.path[index] to because.path[index + 1]) in allowedEdges
                            }
                        }) return@reasonLoop
                    for (sourceId in sources.sourceIds(because)) {
                        if (!options.allowManualCountryMarking && directTerritory && because.sourceKind == EvidenceSourceKind.DIRECT_VISIT &&
                            visits[sourceId]?.visitSource in setOf(null, "MANUAL_USER", "TRAVEL_STORY")) continue
                        val date = when (because.sourceKind) {
                            EvidenceSourceKind.DIRECT_VISIT -> visits[sourceId]?.let(::visitFactDate)
                            EvidenceSourceKind.TRIP_STOP -> stops[sourceId]?.let(::stopFactDate)
                            EvidenceSourceKind.ATTRACTION_ACHIEVEMENT -> achievements[sourceId]?.let {
                                io.tripventory.footprint.application.AnalyticsFactDate(it.occurredOn?.let { day -> WrappedSpan.day(day) }, it.occurredOn != null)
                            }
                            EvidenceSourceKind.FLIGHT -> null
                        } ?: continue
                        add(AnalyticsEvidence(id, AnalyticsKind.COUNTRY, date.span, date.span != null && date.exactDays,
                            AnalyticsSource(AnalyticsKind.COUNTRY, sourceId, because.sourceKind)))
                        if (discoveries != null) {
                            val found = discoveries.getOrPut(id) { mutableSetOf() }
                            if (origin in sources.result.cities || origin in sources.result.places) found.add(origin)
                            // A border sight may prove a chosen side without proving its linked city
                            // belongs to that same country. Never borrow the other side's discovery.
                            sources.nodes[origin]?.withinCityId?.takeIf { city ->
                                city in sources.result.cities && sources.nodes[city]?.territorialUnitIds.orEmpty()
                                    .any { unit -> unit in because.path.drop(1) }
                            }?.let(found::add)
                        }
                        // Membership needs only the first eligible fact per country. The
                        // full evidence reader retains every fact, date and source identity.
                        if (presenceOnly) return@countryLoop
                    }
                }
            }
        }.distinctBy { it.entityId to it.source }
        val evidence = buildList {
            addAll(events)
            // One landing per eligible segment. The recursive UNION also makes
            // each (root, ancestor) unique, so only propagated paths need deduplication.
            val counted = landings.filter { it.counted }
            val roots = counted.map { it.constituentId ?: it.countryId }.distinct().toTypedArray()
            val ancestors = landingAncestors(options, roots)
            val seen = if (presenceOnly) events.mapTo(hashSetOf()) { it.entityId } else null
            counted.forEach { landing ->
                val (span, exact) = landingDate(landing.arrivedOn)
                ancestors[landing.constituentId ?: landing.countryId].orEmpty().forEach countryLoop@ { id ->
                    if (seen != null && !seen.add(id)) return@countryLoop
                    add(AnalyticsEvidence(id, AnalyticsKind.COUNTRY, span, exact,
                        AnalyticsSource(AnalyticsKind.COUNTRY, landing.flightId.toString(), EvidenceSourceKind.FLIGHT)))
                }
            }
        }
        if (discoveries == null) return CountryOverviewEvidence(evidence)
        // Actual flown endpoints and direct ground airport discoveries do not themselves credit a country.
        // Follow only the same allowed territorial edges, including the saved overseas preference.
        val parents = allowedEdges.groupBy({ it.first }, { it.second })
        for (airport in discoveryAirportIds.orEmpty() + sources.result.airports.keys) {
            val root = sources.nodes[airport]?.territorialUnitIds?.singleOrNull() ?: continue
            val pending = ArrayDeque<String>()
            val seen = mutableSetOf<String>()
            pending.add(root)
            while (pending.isNotEmpty()) {
                val id = pending.removeFirst()
                if (!seen.add(id)) continue
                discoveries.getOrPut(id) { mutableSetOf() }.add(airport)
                parents[id].orEmpty().forEach(pending::add)
            }
        }
        val stayEnds = knownStayEnds.mapKeys { it.key.toString() }
        val episodes = evidence.groupBy({ it.entityId }, {
            mappaEpisodeForEvidence(it, stops[it.source.id], stayEnds[it.source.id]?.toKotlinLocalDate())
        })
        return CountryOverviewEvidence(evidence, episodes, discoveries)
    }

    private fun landingAncestors(options: CountryCountingOptions, roots: Array<UUID>): Map<UUID, List<String>> =
        if (roots.isEmpty()) emptyMap() else jdbc.query(
            """WITH RECURSIVE hierarchy(root, geo_entity_id) AS (
                   SELECT seed.id, seed.id FROM unnest(?::uuid[]) AS seed(id)
                   UNION
                   SELECT h.root, relation.parent_geo_entity_id
                     FROM hierarchy h JOIN geo_entity_relationship relation ON relation.child_geo_entity_id = h.geo_entity_id
                    WHERE relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                      AND (relation.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ?)
               ) SELECT h.root, h.geo_entity_id FROM hierarchy h
                 JOIN territorial_unit_detail unit ON unit.geo_entity_id = h.geo_entity_id""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) to rs.getString(2) },
            roots, options.countIntegralOverseasInSovereign,
        ).groupBy({ it.first }, { it.second })

}

/** The accepted country credit supplies one typed episode. A trip-level fallback cannot establish a stop's stay. */
internal fun mappaEpisodeForEvidence(
    evidence: AnalyticsEvidence,
    stop: TripStopFact? = null,
    flightStayEnd: LocalDate? = null,
): MappaEpisode {
    if (evidence.source.factKind == EvidenceSourceKind.TRIP_STOP) {
        val start = stop?.stopStartsOn
        val end = stop?.stopEndsOn
        val year = if (start != null && end != null && start > end) null else (start ?: end)?.year
        return if (start != null && end != null && start <= end) MappaEpisode(year, start, end)
        else MappaEpisode(year, null, null)
    }
    val span = evidence.span
    val year = span?.takeIf { evidence.exactDays || it.start.year == it.end.year }?.start?.year
    val start = span?.start?.takeIf { evidence.exactDays }
    val end = if (evidence.source.factKind == EvidenceSourceKind.FLIGHT) flightStayEnd?.takeIf { start != null && it >= start }
        else span?.end?.takeIf { evidence.exactDays }
    return MappaEpisode(year, start, end)
}

/** A coarse confirmed stay has the recorded period, never a fabricated day or clock. */
private val landingYearPattern = Regex("\\d{4}")
private val landingMonthPattern = Regex("\\d{4}-\\d{2}")
internal fun landingDate(date: String): Pair<WrappedSpan?, Boolean> = when {
    date.length == 10 -> runCatching { WrappedSpan.day(canonicalLandingDay(date).toKotlinLocalDate()) }.getOrNull().let { it to (it != null) }
    landingYearPattern.matches(date) -> runCatching { WrappedSpan.year(date.toInt()) }.getOrNull() to false
    landingMonthPattern.matches(date) -> runCatching {
        WrappedSpan.month(date.substring(0, 4).toInt(), date.substring(5).toInt())
    }.getOrNull() to false
    else -> runCatching { WrappedSpan.day(LocalDate.parse(date)) }.getOrNull().let { it to (it != null) }
}

/** The JDBC landing reader emits ISO YYYY-MM-DD. Avoid the DateTimeFormatter parse
 * machinery per exact landing while preserving its strict ASCII four-digit date grammar. */
private fun canonicalLandingDay(date: String): java.time.LocalDate {
    require(date[4] == '-' && date[7] == '-')
    fun number(start: Int, end: Int): Int {
        var result = 0
        for (index in start until end) {
            val digit = date[index] - '0'
            require(digit in 0..9)
            result = result * 10 + digit
        }
        return result
    }
    return java.time.LocalDate.of(number(0, 4), number(5, 7), number(8, 10))
}
