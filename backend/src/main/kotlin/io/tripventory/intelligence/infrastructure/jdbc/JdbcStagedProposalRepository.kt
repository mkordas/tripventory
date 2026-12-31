package io.tripventory.intelligence.infrastructure.jdbc

import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.ProposalDetails
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.ProposalType
import io.tripventory.intelligence.application.StagedProposal
import io.tripventory.intelligence.application.TripProposal
import io.tripventory.intelligence.application.VisitProposal
import io.tripventory.shared.domain.NameMatchVerdict
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcStagedProposalRepository(
    private val jdbc: JdbcTemplate,
    private val namedJdbc: NamedParameterJdbcTemplate,
    private val objectMapper: ObjectMapper
) {
    fun canonicalEntityTypes(ids: Set<UUID>): Map<UUID, String> {
        if (ids.isEmpty()) return emptyMap()
        return namedJdbc.query(
            """SELECT id, entity_type FROM geo_entity
               WHERE id IN (:ids) AND canonical_entity_id IS NULL
                 AND lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')""".trimIndent(),
            mapOf("ids" to ids)
        ) { rs, _ -> rs.getObject("id", UUID::class.java) to rs.getString("entity_type") }.toMap()
    }

    /** Unique canonical city/attraction with exactly this name (case-insensitive); ambiguous or unknown names return null. */
    private data class PlaceCandidate(val id: UUID, val type: String, val population: Long, val countries: String)

    /**
     * The one place a name means. A full city catalogue holds many cities per name (London, Valencia, Rome), so the AI-stated country
     * narrows them; a remaining tie goes to a country over a sight, or to a clearly larger city, and otherwise stays unmatched.
     */
    fun uniquePlaceByName(name: String, country: String? = null): UUID? {
        val candidates = jdbc.query(
            """SELECT e.id, e.entity_type, coalesce(c.population, 0) AS population,
                      coalesce((SELECT string_agg(lower(p.canonical_name), '|') FROM geo_entity_relationship r
                                JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                                WHERE r.child_geo_entity_id = e.id AND p.entity_type = 'TERRITORIAL_UNIT'), '') AS countries
               FROM geo_entity e LEFT JOIN city_detail c ON c.geo_entity_id = e.id
               WHERE e.entity_type IN ('CITY', 'ATTRACTION', 'TERRITORIAL_UNIT') AND e.canonical_entity_id IS NULL AND e.lifecycle_status = 'ACTIVE'
                 AND e.id IN (SELECT id FROM geo_entity WHERE lower(canonical_name) = lower(?)
                              UNION SELECT geo_entity_id FROM geo_entity_name WHERE lower(name) = lower(?))
               LIMIT 40""".trimIndent(),
            { rs, _ -> PlaceCandidate(rs.getObject("id", UUID::class.java), rs.getString("entity_type"), rs.getLong("population"), rs.getString("countries")) },
            name, name
        )
        val inCountry = country?.let { wanted -> candidates.filter { c -> c.countries.split('|').any { it == wanted.trim().lowercase() } } }.orEmpty()
        val pool = inCountry.ifEmpty { candidates }
        pool.singleOrNull()?.let { return it.id }
        // A country that shares its name with a sight (Iceland, Malta) is the country.
        pool.filter { it.type == "TERRITORIAL_UNIT" }.singleOrNull()?.let { return it.id }
        val cities = pool.filter { it.type == "CITY" }.sortedByDescending { it.population }
        val top = cities.firstOrNull() ?: return null
        val runnerUp = cities.getOrNull(1)?.population ?: 0
        return top.id.takeIf { pool.size == cities.size && top.population > 0 && top.population >= 3 * runnerUp }
    }

    /** Code the existing flight creators accept for a canonical airport: the current IATA code, else its OurAirports ident. */
    fun airportCode(geoEntityId: UUID): String? = jdbc.query(
        "SELECT COALESCE(NULLIF(trim(current_iata_code), ''), source_ident) AS code FROM airport_detail WHERE geo_entity_id = ?",
        { rs, _ -> rs.getString("code") }, geoEntityId
    ).firstOrNull()

    fun hasAirportCode(code: String): Boolean = jdbc.queryForObject(
        "SELECT EXISTS (SELECT 1 FROM airport_detail WHERE current_iata_code = ?)",
        Boolean::class.java, code
    ) == true

    /** The country an airport lies in, if known. */
    fun countryOfAirport(airportId: UUID): UUID? = jdbc.query(
        "SELECT country_geo_entity_id FROM airport_detail WHERE geo_entity_id = ?",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, airportId
    ).firstOrNull()

    /** The city an airport serves, if any. */
    fun cityOfAirport(airportId: UUID): UUID? = jdbc.query(
        "SELECT city_geo_entity_id FROM airport_detail WHERE geo_entity_id = ?",
        { rs, _ -> rs.getObject(1, UUID::class.java) }, airportId
    ).firstOrNull()

    /** Short display label per place: airports show their code, other places their preferred (else any) name. */
    fun placeLabels(ids: Collection<UUID>): Map<UUID, String> = ids.toSet().associateWith { id ->
        airportCode(id) ?: jdbc.query(
            "SELECT name FROM geo_entity_name WHERE geo_entity_id = ? ORDER BY is_preferred_name DESC, (language_tag = 'en') DESC LIMIT 1",
            { rs, _ -> rs.getString("name") }, id
        ).firstOrNull() ?: jdbc.query("SELECT canonical_name FROM geo_entity WHERE id = ?", { rs, _ -> rs.getString(1) }, id).firstOrNull().orEmpty()
    }

    data class AirportOption(val id: UUID, val code: String, val name: String, val cityId: UUID? = null)

    /** Airports with scheduled-service codes for a named city or airport, busiest first (unknown passenger counts last). */
    fun airportsForPlace(place: String): List<AirportOption> = jdbc.query(
        """SELECT a.geo_entity_id AS id, a.city_geo_entity_id, btrim(a.current_iata_code) AS code, e.canonical_name AS name
           FROM airport_detail a
           JOIN geo_entity e ON e.id = a.geo_entity_id
           LEFT JOIN geo_entity city ON city.id = a.city_geo_entity_id
           WHERE btrim(coalesce(a.current_iata_code, '')) <> '' AND e.lifecycle_status = 'ACTIVE'
             AND e.canonical_entity_id IS NULL AND coalesce(a.scheduled_service, TRUE)
             AND (lower(city.canonical_name) = lower(?)
                  OR lower(e.canonical_name) = lower(?)
                  OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = city.id AND lower(n.name) = lower(?))
                  OR EXISTS (SELECT 1 FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.name) = lower(?)))
           ORDER BY a.annual_passengers DESC NULLS LAST, a.current_iata_code LIMIT 8""".trimIndent(),
        { rs, _ -> AirportOption(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getObject("city_geo_entity_id", UUID::class.java)) },
        place, place, place, place
    )

    fun airportOptions(airportId: UUID?, countryId: UUID?): List<AirportOption> =
        if (countryId == null) airportOptionsOfSameCity(requireNotNull(airportId))
        else jdbc.query(
            """SELECT a.geo_entity_id AS id, a.city_geo_entity_id, btrim(a.current_iata_code) AS code, e.canonical_name AS name
               FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
               WHERE a.country_geo_entity_id = ? AND e.lifecycle_status = 'ACTIVE' AND e.canonical_entity_id IS NULL
                 AND btrim(coalesce(a.current_iata_code, '')) <> '' AND coalesce(a.scheduled_service, TRUE)
               ORDER BY a.annual_passengers DESC NULLS LAST, a.current_iata_code""".trimIndent(),
            { rs, _ -> AirportOption(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getObject("city_geo_entity_id", UUID::class.java)) },
            countryId
        )

    fun selectedAirport(airportId: UUID?, countryId: UUID?, selected: UUID?): UUID {
        val id = requireNotNull(selected ?: airportId) { "Choose an airport" }
        if (countryId != null) require(airportOptions(null, countryId).any { it.id == id }) { "Choose one of the offered airports" }
        return id
    }

    /** The airport itself first, then the other airports of its city, so the user can switch to a sibling. */
    fun airportOptionsOfSameCity(airportId: UUID): List<AirportOption> = jdbc.query(
        """SELECT a.geo_entity_id AS id, a.city_geo_entity_id, btrim(a.current_iata_code) AS code, e.canonical_name AS name
           FROM airport_detail a JOIN geo_entity e ON e.id = a.geo_entity_id
           WHERE btrim(coalesce(a.current_iata_code, '')) <> '' AND e.lifecycle_status = 'ACTIVE' AND coalesce(a.scheduled_service, TRUE)
             AND (a.geo_entity_id = ?
                  OR a.city_geo_entity_id = (SELECT city_geo_entity_id FROM airport_detail WHERE geo_entity_id = ? AND city_geo_entity_id IS NOT NULL))
           ORDER BY (a.geo_entity_id = ?) DESC, a.annual_passengers DESC NULLS LAST, a.current_iata_code LIMIT 8""".trimIndent(),
        { rs, _ -> AirportOption(rs.getObject("id", UUID::class.java), rs.getString("code"), rs.getString("name"), rs.getObject("city_geo_entity_id", UUID::class.java)) },
        airportId, airportId, airportId
    )

    fun insert(
        userId: UUID,
        details: ProposalDetails,
        source: ProposalSource,
        confidence: Double?,
        passengerNameVerdict: NameMatchVerdict? = null
    ): StagedProposal {
        val type = when (details) {
            is FlightProposal -> ProposalType.FLIGHT_PROPOSAL
            is TripProposal -> ProposalType.TRIP_PROPOSAL
            is VisitProposal -> ProposalType.VISIT_PROPOSAL
        }
        return jdbc.query(
            """INSERT INTO import_staging_proposal(id, user_id, proposal_type, source, confidence, details, passenger_name_verdict)
               VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)
               RETURNING id, proposal_type, source, confidence, details, created_at, passenger_name_verdict""".trimIndent(),
            { rs, _ -> mapProposal(rs) },
            UUID.randomUUID(), userId, type.name, source.name, confidence,
            objectMapper.writeValueAsString(details), passengerNameVerdict?.name
        ).single()
    }

    fun list(userId: UUID): List<StagedProposal> = jdbc.query(
        """SELECT id, proposal_type, source, confidence, details, created_at, passenger_name_verdict
           FROM import_staging_proposal WHERE user_id = ? ORDER BY created_at DESC, id""".trimIndent(),
        { rs, _ -> mapProposal(rs) }, userId
    )

    fun lock(userId: UUID, id: UUID): StagedProposal? = jdbc.query(
        """SELECT id, proposal_type, source, confidence, details, created_at, passenger_name_verdict
           FROM import_staging_proposal WHERE user_id = ? AND id = ? FOR UPDATE""".trimIndent(),
        { rs, _ -> mapProposal(rs) }, userId, id
    ).singleOrNull()

    fun replaceDetails(userId: UUID, id: UUID, details: ProposalDetails) {
        jdbc.update("UPDATE import_staging_proposal SET details = ?::jsonb WHERE user_id = ? AND id = ?", objectMapper.writeValueAsString(details), userId, id)
    }

    fun delete(userId: UUID, id: UUID) {
        jdbc.update("DELETE FROM import_staging_proposal WHERE user_id = ? AND id = ?", userId, id)
    }

    private fun mapProposal(rs: ResultSet): StagedProposal {
        val detailsClass = when (ProposalType.valueOf(rs.getString("proposal_type"))) {
            ProposalType.FLIGHT_PROPOSAL -> FlightProposal::class.java
            ProposalType.TRIP_PROPOSAL -> TripProposal::class.java
            ProposalType.VISIT_PROPOSAL -> VisitProposal::class.java
        }
        val verdict = rs.getString("passenger_name_verdict")?.let(NameMatchVerdict::valueOf)
        return StagedProposal(
            id = rs.getObject("id", UUID::class.java),
            source = ProposalSource.valueOf(rs.getString("source")),
            confidence = rs.getObject("confidence", Double::class.javaObjectType),
            details = objectMapper.readValue(rs.getString("details"), detailsClass),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            passengerNameVerdict = verdict
        )
    }
}
