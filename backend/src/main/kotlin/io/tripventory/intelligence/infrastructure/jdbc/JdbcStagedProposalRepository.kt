package io.tripventory.intelligence.infrastructure.jdbc

import io.tripventory.intelligence.application.FlightProposal
import io.tripventory.intelligence.application.ProposalDetails
import io.tripventory.intelligence.application.ProposalSource
import io.tripventory.intelligence.application.ProposalType
import io.tripventory.intelligence.application.StagedProposal
import io.tripventory.intelligence.application.TripProposal
import io.tripventory.intelligence.application.VisitProposal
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
    fun uniqueCityOrAttractionByName(name: String): UUID? = jdbc.query(
        """SELECT DISTINCT e.id FROM geo_entity_name n JOIN geo_entity e ON e.id = n.geo_entity_id
           WHERE lower(n.name) = lower(?) AND e.entity_type IN ('CITY', 'ATTRACTION') AND e.canonical_entity_id IS NULL
             AND e.lifecycle_status = 'ACTIVE' LIMIT 2""".trimIndent(),
        { rs, _ -> rs.getObject("id", UUID::class.java) }, name
    ).singleOrNull()

    /** Code the existing flight creators accept for a canonical airport: the current IATA code, else its OurAirports ident. */
    fun airportCode(geoEntityId: UUID): String? = jdbc.query(
        "SELECT COALESCE(NULLIF(trim(current_iata_code), ''), source_ident) AS code FROM airport_detail WHERE geo_entity_id = ?",
        { rs, _ -> rs.getString("code") }, geoEntityId
    ).firstOrNull()

    /** Short display label per place: airports show their code, other places their preferred (else any) name. */
    fun placeLabels(ids: Collection<UUID>): Map<UUID, String> = ids.toSet().associateWith { id ->
        airportCode(id) ?: jdbc.query(
            "SELECT name FROM geo_entity_name WHERE geo_entity_id = ? ORDER BY is_preferred_name DESC, (language_tag = 'en') DESC LIMIT 1",
            { rs, _ -> rs.getString("name") }, id
        ).firstOrNull() ?: ""
    }

    fun insert(userId: UUID, details: ProposalDetails, source: ProposalSource, confidence: Double?): StagedProposal {
        val type = when (details) {
            is FlightProposal -> ProposalType.FLIGHT_PROPOSAL
            is TripProposal -> ProposalType.TRIP_PROPOSAL
            is VisitProposal -> ProposalType.VISIT_PROPOSAL
        }
        return jdbc.query(
            """INSERT INTO import_staging_proposal(id, user_id, proposal_type, source, confidence, details)
               VALUES (?, ?, ?, ?, ?, ?::jsonb) RETURNING id, proposal_type, source, confidence, details, created_at""".trimIndent(),
            { rs, _ -> mapProposal(rs) }, UUID.randomUUID(), userId, type.name, source.name, confidence,
            objectMapper.writeValueAsString(details)
        ).single()
    }

    fun list(userId: UUID): List<StagedProposal> = jdbc.query(
        """SELECT id, proposal_type, source, confidence, details, created_at
           FROM import_staging_proposal WHERE user_id = ? ORDER BY created_at DESC, id""".trimIndent(),
        { rs, _ -> mapProposal(rs) }, userId
    )

    fun lock(userId: UUID, id: UUID): StagedProposal? = jdbc.query(
        """SELECT id, proposal_type, source, confidence, details, created_at
           FROM import_staging_proposal WHERE user_id = ? AND id = ? FOR UPDATE""".trimIndent(),
        { rs, _ -> mapProposal(rs) }, userId, id
    ).singleOrNull()

    fun delete(userId: UUID, id: UUID) {
        jdbc.update("DELETE FROM import_staging_proposal WHERE user_id = ? AND id = ?", userId, id)
    }

    private fun mapProposal(rs: ResultSet): StagedProposal {
        val detailsClass = when (ProposalType.valueOf(rs.getString("proposal_type"))) {
            ProposalType.FLIGHT_PROPOSAL -> FlightProposal::class.java
            ProposalType.TRIP_PROPOSAL -> TripProposal::class.java
            ProposalType.VISIT_PROPOSAL -> VisitProposal::class.java
        }
        return StagedProposal(
            id = rs.getObject("id", UUID::class.java),
            source = ProposalSource.valueOf(rs.getString("source")),
            confidence = rs.getObject("confidence", Double::class.javaObjectType),
            details = objectMapper.readValue(rs.getString("details"), detailsClass),
            createdAt = rs.getTimestamp("created_at").toInstant()
        )
    }
}
