package io.tripventory.story.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.shared.api.StoryCommitRequestDto
import io.tripventory.shared.api.StoryCommitResponseDto
import io.tripventory.shared.api.TimelineImportReceiptDto
import io.tripventory.shared.api.TimelineUndoResultDto
import io.tripventory.shared.domain.timeline.TimelineImport
import io.tripventory.visits.application.VisitEpisodeService
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.security.MessageDigest
import java.time.LocalDate
import java.util.UUID

/**
 * A Timeline receipt is stored in the existing operation ledger, in the same commit transaction.
 * It stores only created IDs and SHA-256 snapshots, not a second copy of the user's location history.
 * Undo rechecks under the same per-user writer lock and never requests cascading activity deletion.
 */
@Service
class TimelineUndoStore(
    private val jdbc: JdbcTemplate,
    private val lock: UserTimelineLock,
    private val visits: VisitEpisodeService,
    private val journeys: JourneyService,
    private val mapper: ObjectMapper,
) {
    data class VisitSnapshot(val id: String, val fingerprint: String, val journeyIds: List<String>)
    data class JourneySnapshot(val id: String, val fingerprint: String)
    data class Ledger(val timelineV1: Boolean = true, val response: StoryCommitResponseDto,
                      val visits: List<VisitSnapshot>, val journeys: List<JourneySnapshot>, val undo: TimelineUndoResultDto? = null)

    /** Called under the StoryCommitService timeline lock, before any mutation. */
    fun validateSelection(userId: UUID, request: StoryCommitRequestDto) {
        require(request.draftId == null && request.standaloneFlights.isEmpty() && request.standaloneVisits.isEmpty() &&
            request.acceptedSuggestions.isEmpty() && request.saveInferredBase == null &&
            request.journeys.all { it.included && it.flights.isEmpty() && it.legs.isEmpty() && it.visits.isNotEmpty() && it.visits.all { v -> v.included } }) {
            "Timeline can save only explicitly selected visits, not flights, draft data or suggested additions"
        }
        val selected = request.journeys.flatMap { it.visits }
        require(selected.size in 1..TimelineImport.MOST) { "Select a bounded number of Timeline visits" }
        val seen = mutableMapOf<UUID, MutableList<Pair<LocalDate, LocalDate>>>()
        for (visit in selected) {
            val entity = UUID.fromString(requireNotNull(visit.geoEntityId))
            require(!visit.needsResolution && visit.time.precision in setOf("EXACT_DAY", "DATE_RANGE")) { "Resolve the place and exact visit days before saving" }
            val start = LocalDate.parse(requireNotNull(visit.time.startsOn))
            val end = visit.time.endsOn?.let(LocalDate::parse) ?: start
            require(!end.isBefore(start))
            val ranges = seen.getOrPut(entity) { mutableListOf() }
            if (ranges.any { (a,b) -> !b.isBefore(start) && !end.isBefore(a) }) throw ConflictException("Timeline selections overlap; compare again")
            ranges += start to end
            val existing = jdbc.queryForObject(
                """SELECT count(*) FROM visit_episode v JOIN activity a ON a.id=v.activity_id AND a.user_id=v.user_id
                   WHERE v.user_id=? AND v.geo_entity_id=? AND a.deleted_at IS NULL AND a.status<>'SOFT_DELETED'
                     AND (v.starts_on IS NULL OR v.starts_on<=?) AND (v.ends_on IS NULL OR v.ends_on>=?)""".trimIndent(),
                Int::class.java, userId, entity, end, start,
            ) ?: 0
            if (existing != 0) throw ConflictException("A visit changed since comparison; review the account again")
        }
    }

    /** The caller inserts this value into story_commit_operation inside the commit transaction. */
    fun encode(userId: UUID, response: StoryCommitResponseDto): String {
        val recordedVisits = visitSnapshots(userId, response.createdVisitIds)
        val recordedJourneys = journeySnapshots(userId, response.createdJourneyIds)
        check(recordedVisits.size == response.createdVisitIds.size && recordedJourneys.size == response.createdJourneyIds.size)
        return mapper.writeValueAsString(Ledger(response = response, visits = recordedVisits, journeys = recordedJourneys))
    }

    fun replay(payload: String): StoryCommitResponseDto {
        val receipt = decode(payload)
        return if (receipt.undo == null) receipt.response.copy(replayed = true)
        else receipt.response.copy(replayed = true, createdJourneyIds = emptyList(), createdVisitIds = emptyList(), totalVisitsAdded = 0, journeysAdded = 0, repeatVisitsAdded = 0, reveal = null, timelineUndone = true)
    }

    @Transactional(readOnly = true)
    fun recent(userId: UUID): List<TimelineImportReceiptDto> = jdbc.query(
        """SELECT result_payload::text, created_at::text FROM story_commit_operation
           WHERE user_id=? AND jsonb_exists(result_payload,'timelineV1') ORDER BY created_at DESC, operation_id DESC LIMIT 20""".trimIndent(),
        { rs, _ -> decode(rs.getString(1)).let { ledger -> TimelineImportReceiptDto(ledger.response.operationId, rs.getString(2),
            ledger.visits.size, ledger.journeys.size, ledger.undo) } }, userId,
    )

    @Transactional
    fun undo(userId: UUID, operationId: UUID): TimelineUndoResultDto {
        lock.lock(userId)
        val payload = jdbc.query(
            """SELECT result_payload::text FROM story_commit_operation WHERE user_id=? AND operation_id=?
               AND jsonb_exists(result_payload,'timelineV1')""".trimIndent(), { rs, _ -> rs.getString(1) }, userId, operationId
        ).singleOrNull() ?: throw NotFoundException("Timeline import receipt was not found")
        val ledger = decode(payload)
        ledger.undo?.let { return it }
        val liveVisits = visitSnapshots(userId, ledger.visits.map { it.id }).associateBy { it.id }
        val liveJourneys = journeySnapshots(userId, ledger.journeys.map { it.id }).associateBy { it.id }
        val unchangedJourneys = ledger.journeys.filter { liveJourneys[it.id] == it }.mapTo(hashSetOf()) { it.id }
        // If a journey was edited, keep its original visits too. A changed membership, related activity,
        // visit child, dates or note changes the individual snapshot and must never be silently discarded.
        val removable = ledger.visits.filter { liveVisits[it.id] == it && it.journeyIds.all { id -> id in unchangedJourneys } }
        val removedIds = removable.mapTo(hashSetOf()) { it.id }
        val emptyJourneys = ledger.journeys.filter { it.id in unchangedJourneys &&
            ledger.visits.filter { visit -> it.id in visit.journeyIds }.all { visit -> visit.id in removedIds } }
        for (visit in removable) visits.softDelete(userId, UUID.fromString(visit.id))
        for (journey in emptyJourneys) journeys.softDelete(userId, UUID.fromString(journey.id), false)
        val result = TimelineUndoResultDto(operationId.toString(), removable.size,
            liveVisits.size - removable.size, ledger.visits.size - liveVisits.size,
            emptyJourneys.size, liveJourneys.size - emptyJourneys.size)
        check(jdbc.update("UPDATE story_commit_operation SET result_payload=?::jsonb WHERE user_id=? AND operation_id=?",
            mapper.writeValueAsString(ledger.copy(undo = result)), userId, operationId) == 1)
        return result
    }

    private fun decode(payload: String): Ledger = mapper.readValue(payload, Ledger::class.java).also { check(it.timelineV1) }
    private fun fingerprint(value: String): String = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    private fun marks(ids: List<String>) = ids.joinToString(",") { "?" }

    private fun visitSnapshots(userId: UUID, ids: List<String>): List<VisitSnapshot> {
        if (ids.isEmpty()) return emptyList()
        return jdbc.query(
            """SELECT v.id, jsonb_build_array(to_jsonb(v),to_jsonb(a),
                 (SELECT jsonb_agg(to_jsonb(s) ORDER BY s.country_geo_entity_id) FROM visit_episode_country_scope s WHERE s.visit_episode_id=v.id),
                 (SELECT jsonb_agg(to_jsonb(m) ORDER BY m.id) FROM travel_journey_member m WHERE m.user_id=v.user_id AND m.activity_id=v.activity_id),
                 (SELECT jsonb_agg(to_jsonb(r) ORDER BY r.id) FROM activity_relation r WHERE r.user_id=v.user_id AND (r.activity_id=v.activity_id OR r.related_activity_id=v.activity_id)),
                 (SELECT jsonb_agg(to_jsonb(child) ORDER BY child.id) FROM visit_episode child WHERE child.user_id=v.user_id AND child.parent_episode_id=v.id))::text,
                 ARRAY(SELECT m.journey_id::text FROM travel_journey_member m WHERE m.user_id=v.user_id AND m.activity_id=v.activity_id ORDER BY m.journey_id)
               FROM visit_episode v JOIN activity a ON a.id=v.activity_id AND a.user_id=v.user_id
               WHERE v.user_id=? AND v.id IN (${marks(ids)}) AND a.deleted_at IS NULL AND a.status<>'SOFT_DELETED' ORDER BY v.id""".trimIndent(),
            { rs, _ -> VisitSnapshot(rs.getString(1), fingerprint(rs.getString(2)), (rs.getArray(3).array as Array<*>).map { it.toString() }) },
            userId, *ids.map(UUID::fromString).toTypedArray(),
        )
    }

    private fun journeySnapshots(userId: UUID, ids: List<String>): List<JourneySnapshot> {
        if (ids.isEmpty()) return emptyList()
        return jdbc.query(
            """SELECT j.id, jsonb_build_array(to_jsonb(j),to_jsonb(a),
                 (SELECT jsonb_agg(to_jsonb(m) ORDER BY m.id) FROM travel_journey_member m WHERE m.user_id=j.user_id AND m.journey_id=j.id),
                 (SELECT jsonb_agg(to_jsonb(l) ORDER BY l.id) FROM travel_journey_leg l WHERE l.user_id=j.user_id AND l.journey_id=j.id),
                 (SELECT jsonb_agg(to_jsonb(e) ORDER BY e.id) FROM travel_journey_order_edge e WHERE e.user_id=j.user_id AND e.journey_id=j.id),
                 (SELECT jsonb_agg(to_jsonb(r) ORDER BY r.id) FROM activity_relation r WHERE r.user_id=j.user_id AND (r.activity_id=j.activity_id OR r.related_activity_id=j.activity_id)))::text
               FROM travel_journey j JOIN activity a ON a.id=j.activity_id AND a.user_id=j.user_id
               WHERE j.user_id=? AND j.id IN (${marks(ids)}) AND a.deleted_at IS NULL AND a.status<>'SOFT_DELETED' ORDER BY j.id""".trimIndent(),
            { rs, _ -> JourneySnapshot(rs.getString(1), fingerprint(rs.getString(2))) }, userId, *ids.map(UUID::fromString).toTypedArray(),
        )
    }
}
