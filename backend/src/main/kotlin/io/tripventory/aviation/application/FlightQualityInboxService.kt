package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTime
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.imports.application.CsvImportIssue
import io.tripventory.shared.domain.ActivityId
import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityKind
import io.tripventory.shared.domain.ActivityStatus
import io.tripventory.shared.domain.EvaluatedFlightQualityIssue
import io.tripventory.shared.domain.FlightQualityCsvRowInput
import io.tripventory.shared.domain.FlightQualityFlightInput
import io.tripventory.shared.domain.FlightQualityIssueStatus
import io.tripventory.shared.domain.FlightQualityProposalCode
import io.tripventory.shared.domain.FlightQualityResolutionAction
import io.tripventory.shared.domain.FlightQualityRuleEvaluator
import io.tripventory.shared.domain.FlightQualityRuleId
import io.tripventory.shared.domain.FlightQualityTargetKind
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.ProposedFlightCorrectionSpec
import io.tripventory.shared.domain.QualityAirportSnapshot
import io.tripventory.shared.domain.QualityMomentSnapshot
import io.tripventory.shared.domain.TemporalRange
import io.tripventory.shared.domain.TimelineValidator
import io.tripventory.shared.domain.UserId
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet
import java.sql.Timestamp
import java.sql.Types
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

data class ProposedCorrectionView(
    val summaryCode: String,
    val targetStatus: String? = null,
    val actualDeparture: FlightMomentInput? = null,
    val actualArrival: FlightMomentInput? = null,
    val scheduledDeparture: FlightMomentInput? = null,
    val scheduledArrival: FlightMomentInput? = null
)

data class FlightQualityIssueView(
    val id: UUID,
    val ruleId: String,
    val severity: String,
    val status: String,
    val targetKind: String,
    val flightId: UUID? = null,
    val csvBatchId: UUID? = null,
    val csvRowNumber: Int? = null,
    val flightNumber: String? = null,
    val originIata: String? = null,
    val destinationIata: String? = null,
    val departureLocal: String? = null,
    val detailCode: String,
    val detailArgs: List<String> = emptyList(),
    val proposedCorrection: ProposedCorrectionView? = null,
    val resolutionAction: String? = null,
    val dismissReason: String? = null,
    val createdAt: Instant,
    val updatedAt: Instant,
    val resolvedAt: Instant? = null,
    val dismissedAt: Instant? = null
)

data class FlightQualityInboxView(
    val openCount: Int,
    val resolvedCount: Int,
    val dismissedCount: Int,
    val countsByRule: Map<String, Int>,
    val issues: List<FlightQualityIssueView>
)

@Service
class FlightQualityInboxService(
    private val jdbc: JdbcTemplate,
    private val flightRepository: FlightActivityRepository,
    private val flightCorrectionService: FlightCorrectionService,
    private val objectMapper: ObjectMapper
) {
    /** Re-evaluates the user's flights and CSV rows, stores new findings, then returns the inbox. */
    @Transactional
    fun listInbox(userId: UUID, statusFilter: String? = null, ruleFilter: String? = null): FlightQualityInboxView {
        parseStatusFilter(statusFilter)
        parseRuleFilter(ruleFilter)
        flightRepository.lockUserTimeline(userId)
        syncUserIssues(userId, Instant.now())
        return readInbox(userId, statusFilter, ruleFilter)
    }

    /** Pure read of the stored inbox (no evaluation, no writes); call [listInbox] to refresh first. */
    @Transactional(readOnly = true)
    fun readInbox(userId: UUID, statusFilter: String? = null, ruleFilter: String? = null): FlightQualityInboxView {
        val parsedStatus = parseStatusFilter(statusFilter)
        val parsedRule = parseRuleFilter(ruleFilter)
        val statusCounts = HashMap<String, Int>()
        val openByRule = HashMap<String, Int>()
        jdbc.query(
            "SELECT status, rule_id, count(*) AS n FROM flight_quality_issue WHERE user_id = ? GROUP BY status, rule_id",
            { rs, _ ->
                val n = rs.getInt("n")
                statusCounts.merge(rs.getString("status"), n, Int::plus)
                if (rs.getString("status") == FlightQualityIssueStatus.OPEN.name) openByRule[rs.getString("rule_id")] = n
            },
            userId
        )
        val countsByRule = FlightQualityRuleId.entries.associate { it.name to (openByRule[it.name] ?: 0) }
        val filtered = loadUserIssues(userId, parsedStatus, parsedRule)

        return FlightQualityInboxView(
            openCount = statusCounts[FlightQualityIssueStatus.OPEN.name] ?: 0,
            resolvedCount = statusCounts[FlightQualityIssueStatus.RESOLVED.name] ?: 0,
            dismissedCount = statusCounts[FlightQualityIssueStatus.DISMISSED.name] ?: 0,
            countsByRule = countsByRule,
            issues = filtered
        )
    }

    @Transactional
    fun resolve(userId: UUID, issueId: UUID, applyProposedCorrection: Boolean = true): FlightQualityIssueView {
        flightRepository.lockUserTimeline(userId)
        // Refresh proposals and auto-resolve externally fixed issues before locking/applying, so stale proposals cannot overwrite newer edits.
        syncUserIssues(userId, Instant.now())
        val issue = lockIssue(userId, issueId)
        if (issue.status != FlightQualityIssueStatus.OPEN.name) {
            throw ConflictException("Quality issue is already ${issue.status.lowercase()}")
        }

        if (issue.targetKind == FlightQualityTargetKind.CSV_IMPORT_ROW.name) {
            // The only way to "fix" a broken CSV row inside the inbox is to take it out of the import.
            val removed = jdbc.update(
                """UPDATE csv_import_row r SET row_state = 'SKIPPED', reviewed = TRUE, skipped_invalid = TRUE
                   FROM csv_import_batch b
                   WHERE r.batch_id = b.id AND b.user_id = ? AND b.status <> 'COMMITTED'
                     AND r.batch_id = ? AND r.row_number = ? AND r.row_state = 'INVALID'""".trimIndent(),
                userId, issue.csvBatchId, issue.csvRowNumber
            )
            if (removed != 1) throw ConflictException("That CSV row is no longer part of an open import")
            jdbc.update(
                """UPDATE flight_quality_issue
                   SET status = 'RESOLVED', resolution_action = ?, resolved_at = now(), updated_at = now()
                   WHERE id = ? AND user_id = ?""".trimIndent(),
                FlightQualityResolutionAction.REMOVED_FROM_IMPORT, issueId, userId
            )
            return loadIssueById(userId, issueId)
        }

        val proposal = issue.proposedCorrection
        val action = if (applyProposedCorrection && proposal != null && issue.targetKind == FlightQualityTargetKind.FLIGHT.name && issue.flightId != null) {
            applyProposal(userId, issue.flightId, proposal)
            FlightQualityResolutionAction.APPLIED_PROPOSED_CORRECTION
        } else {
            FlightQualityResolutionAction.MARKED_RESOLVED
        }

        jdbc.update(
            """UPDATE flight_quality_issue
               SET status = 'RESOLVED', resolution_action = ?, resolved_at = now(), updated_at = now()
               WHERE id = ? AND user_id = ?""".trimIndent(),
            action, issueId, userId
        )
        return loadIssueById(userId, issueId)
    }

    @Transactional
    fun dismiss(userId: UUID, issueId: UUID, reason: String? = null): FlightQualityIssueView {
        val cleanedReason = reason?.trim()?.takeIf(String::isNotBlank)
        require(cleanedReason == null || cleanedReason.length <= 500) { "Dismiss reason must be 500 characters or fewer" }

        flightRepository.lockUserTimeline(userId)
        val issue = lockIssue(userId, issueId)
        if (issue.status != FlightQualityIssueStatus.OPEN.name) {
            throw ConflictException("Quality issue is already ${issue.status.lowercase()}")
        }

        jdbc.update(
            """UPDATE flight_quality_issue
               SET status = 'DISMISSED', dismiss_reason = ?, dismissed_at = now(), updated_at = now()
               WHERE id = ? AND user_id = ?""".trimIndent(),
            cleanedReason, issueId, userId
        )
        return loadIssueById(userId, issueId)
    }

    @Transactional
    fun reopen(userId: UUID, issueId: UUID): FlightQualityIssueView {
        flightRepository.lockUserTimeline(userId)
        val issue = lockIssue(userId, issueId)
        if (issue.status != FlightQualityIssueStatus.DISMISSED.name) {
            throw ConflictException("Only dismissed quality issues can be reopened")
        }
        val activeKeys = evaluateAllForUser(userId, Instant.now()).mapTo(HashSet()) { "${it.ruleId.name}|${it.targetKey}" }
        if ("${issue.ruleId}|${issue.targetKey}" !in activeKeys) {
            throw ConflictException("The underlying flight data no longer has this quality issue")
        }

        jdbc.update(
            """UPDATE flight_quality_issue
               SET status = 'OPEN', dismiss_reason = NULL, dismissed_at = NULL, updated_at = now()
               WHERE id = ? AND user_id = ?""".trimIndent(),
            issueId, userId
        )
        return loadIssueById(userId, issueId)
    }

    private fun evaluateAllForUser(userId: UUID, now: Instant): List<EvaluatedFlightQualityIssue> {
        val evaluated = mutableListOf<EvaluatedFlightQualityIssue>()
        loadFlightsForEvaluation(userId).forEach { input ->
            evaluated += FlightQualityRuleEvaluator.evaluateFlight(input, now.toEpochMilli())
        }
        loadInvalidCsvRowsForEvaluation(userId).forEach { input ->
            evaluated += FlightQualityRuleEvaluator.evaluateCsvImportRow(input)
        }
        return evaluated
    }

    private fun syncUserIssues(userId: UUID, now: Instant) {
        val evaluated = evaluateAllForUser(userId, now)

        val existingByKey = jdbc.query(
            """SELECT id, rule_id, target_key, status, issue_fingerprint, resolution_action,
                      proposed_correction IS NOT NULL AS has_proposal
               FROM flight_quality_issue
               WHERE user_id = ?""".trimIndent(),
            { rs, _ ->
                StoredIssueSummary(
                    id = rs.getObject("id", UUID::class.java),
                    ruleId = rs.getString("rule_id"),
                    targetKey = rs.getString("target_key"),
                    status = rs.getString("status"),
                    fingerprint = rs.getString("issue_fingerprint"),
                    resolutionAction = rs.getString("resolution_action"),
                    hasProposal = rs.getBoolean("has_proposal")
                )
            },
            userId
        ).associateBy { "${it.ruleId}|${it.targetKey}" }

        val activeKeys = HashSet<String>(evaluated.size)
        evaluated.forEach { item ->
            val key = "${item.ruleId.name}|${item.targetKey}"
            activeKeys += key
            val existing = existingByKey[key]
            val detailArgsJson = objectMapper.writeValueAsString(item.detailArgs)
            val proposalJson = item.proposedCorrection?.toView()?.let(objectMapper::writeValueAsString)

            if (existing == null) {
                jdbc.update(
                    """INSERT INTO flight_quality_issue(
                         id, user_id, rule_id, severity, status, target_kind, target_key,
                         flight_activity_id, csv_batch_id, csv_row_number, issue_fingerprint,
                         detail_code, detail_args, proposed_correction
                       ) VALUES (?, ?, ?, ?, 'OPEN', ?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?::jsonb)""".trimIndent()
                ) { ps ->
                    ps.setObject(1, UUID.randomUUID())
                    ps.setObject(2, userId)
                    ps.setString(3, item.ruleId.name)
                    ps.setString(4, item.severity.name)
                    ps.setString(5, item.targetKind.name)
                    ps.setString(6, item.targetKey)
                    if (item.flightId != null) ps.setObject(7, UUID.fromString(item.flightId)) else ps.setNull(7, Types.OTHER)
                    if (item.csvBatchId != null) ps.setObject(8, UUID.fromString(item.csvBatchId)) else ps.setNull(8, Types.OTHER)
                    if (item.csvRowNumber != null) ps.setInt(9, item.csvRowNumber!!) else ps.setNull(9, Types.INTEGER)
                    ps.setString(10, item.fingerprint)
                    ps.setString(11, item.detailCode)
                    ps.setString(12, detailArgsJson)
                    if (proposalJson != null) ps.setString(13, proposalJson) else ps.setNull(13, Types.VARCHAR)
                }
            } else if (existing.fingerprint != item.fingerprint ||
                (existing.status == FlightQualityIssueStatus.RESOLVED.name &&
                    existing.resolutionAction == FlightQualityResolutionAction.FIXED_EXTERNALLY)
            ) {
                // (Also reopens issues that were auto-resolved after an external fix but have regressed.)
                // Underlying data changed and still violates the rule: refresh details and reopen.
                jdbc.update(
                    """UPDATE flight_quality_issue
                       SET severity = ?, status = 'OPEN', issue_fingerprint = ?, detail_code = ?,
                           detail_args = ?::jsonb, proposed_correction = ?::jsonb,
                           resolution_action = NULL, resolved_at = NULL, dismiss_reason = NULL, dismissed_at = NULL,
                           updated_at = now()
                       WHERE id = ? AND user_id = ?""".trimIndent(),
                    item.severity.name, item.fingerprint, item.detailCode, detailArgsJson, proposalJson, existing.id, userId
                )
            } else if (existing.hasProposal || proposalJson != null) {
                // Two SQL NULLs cannot differ. For any present proposal (including JSON null),
                // keep the existing comparison and refresh without reopening the issue.
                jdbc.update(
                    """UPDATE flight_quality_issue SET proposed_correction = ?::jsonb
                       WHERE id = ? AND user_id = ? AND proposed_correction IS DISTINCT FROM ?::jsonb""".trimIndent(),
                    proposalJson, existing.id, userId, proposalJson
                )
            }
        }

        // Auto-resolve any OPEN issues whose underlying rule no longer fires.
        existingByKey.forEach { (key, existing) ->
            if (existing.status == FlightQualityIssueStatus.OPEN.name && key !in activeKeys) {
                jdbc.update(
                    """UPDATE flight_quality_issue
                       SET status = 'RESOLVED', resolution_action = ?, resolved_at = now(), updated_at = now()
                       WHERE id = ? AND user_id = ?""".trimIndent(),
                    FlightQualityResolutionAction.FIXED_EXTERNALLY, existing.id, userId
                )
            }
        }
    }

    private fun applyProposal(userId: UUID, flightId: UUID, proposal: ProposedCorrectionView) {
        when (proposal.summaryCode) {
            FlightQualityProposalCode.CONFIRM_AS_COMPLETED,
            FlightQualityProposalCode.CONFIRM_AS_PLANNED -> {
                val version = jdbc.query(
                    "SELECT row_version FROM activity WHERE id = ? AND user_id = ? AND deleted_at IS NULL",
                    { rs, _ -> rs.getLong("row_version") }, flightId, userId
                ).firstOrNull() ?: throw NotFoundException("Flight was not found")
                val targetStatus = proposal.targetStatus?.let(FlightStatus::valueOf)
                    ?: throw IllegalArgumentException("Proposed status is missing")
                flightCorrectionService.correct(
                    userId = userId,
                    flightId = flightId,
                    command = FlightCorrectionCommand(
                        expectedVersion = version,
                        status = targetStatus,
                        actualDeparture = proposal.actualDeparture,
                        actualArrival = proposal.actualArrival
                    )
                )
            }
            FlightQualityProposalCode.ALIGN_AIRPORT_TIME_ZONE -> applyZoneAlignment(userId, flightId, proposal)
            else -> throw IllegalArgumentException("Unsupported proposed correction: ${proposal.summaryCode}")
        }
    }

    private fun applyZoneAlignment(userId: UUID, flightId: UUID, proposal: ProposedCorrectionView) {
        val current = jdbc.query(
            """SELECT a.row_version, f.flight_status,
                      f.scheduled_departure_zone, f.scheduled_departure_offset, f.scheduled_departure_at,
                      f.scheduled_arrival_zone, f.scheduled_arrival_offset, f.scheduled_arrival_at,
                      f.actual_departure_zone, f.actual_departure_offset, f.actual_departure_at,
                      f.actual_arrival_zone, f.actual_arrival_offset, f.actual_arrival_at
               FROM flight_activity f
               JOIN activity a ON a.id = f.activity_id
               WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL AND f.time_precision = 'EXACT_INSTANT'
               FOR UPDATE OF a, f""".trimIndent(),
            { rs, _ ->
                CurrentFlightZoneRow(
                    rowVersion = rs.getLong("row_version"),
                    status = FlightStatus.valueOf(rs.getString("flight_status")),
                    schedDepZone = rs.getString("scheduled_departure_zone"),
                    schedDepOffset = rs.getString("scheduled_departure_offset"),
                    schedDepAt = rs.getTimestamp("scheduled_departure_at").toInstant(),
                    schedArrZone = rs.getString("scheduled_arrival_zone"),
                    schedArrOffset = rs.getString("scheduled_arrival_offset"),
                    schedArrAt = rs.getTimestamp("scheduled_arrival_at").toInstant(),
                    actDepZone = rs.getString("actual_departure_zone"),
                    actDepOffset = rs.getString("actual_departure_offset"),
                    actDepAt = rs.getTimestamp("actual_departure_at")?.toInstant(),
                    actArrZone = rs.getString("actual_arrival_zone"),
                    actArrOffset = rs.getString("actual_arrival_offset"),
                    actArrAt = rs.getTimestamp("actual_arrival_at")?.toInstant()
                )
            },
            flightId, userId
        ).firstOrNull() ?: throw NotFoundException("Flight was not found")

        val resolvedSchedDep = proposal.scheduledDeparture?.toFlightTime()
            ?.takeIf { it.zoneId.id != current.schedDepZone || it.offset.id != current.schedDepOffset || it.instant != current.schedDepAt }
        val resolvedSchedArr = proposal.scheduledArrival?.toFlightTime()
            ?.takeIf { it.zoneId.id != current.schedArrZone || it.offset.id != current.schedArrOffset || it.instant != current.schedArrAt }
        val resolvedActDep = proposal.actualDeparture?.toFlightTime()
            ?.takeIf { it.zoneId.id != current.actDepZone || it.offset.id != current.actDepOffset || it.instant != current.actDepAt }
        val resolvedActArr = proposal.actualArrival?.toFlightTime()
            ?.takeIf { it.zoneId.id != current.actArrZone || it.offset.id != current.actArrOffset || it.instant != current.actArrAt }

        if (resolvedSchedDep == null && resolvedSchedArr == null && resolvedActDep == null && resolvedActArr == null) {
            return
        }

        val nextSchedDepAt = resolvedSchedDep?.instant ?: current.schedDepAt
        val nextSchedArrAt = resolvedSchedArr?.instant ?: current.schedArrAt
        require(nextSchedDepAt.isBefore(nextSchedArrAt)) { "Proposed scheduled times must have departure before arrival" }

        val nextActDepAt = resolvedActDep?.instant ?: current.actDepAt
        val nextActArrAt = resolvedActArr?.instant ?: current.actArrAt
        if (nextActDepAt != null && nextActArrAt != null) {
            require(nextActDepAt.isBefore(nextActArrAt)) { "Proposed actual times must have departure before arrival" }
        }

        val effectiveStart = nextActDepAt ?: nextSchedDepAt
        val effectiveEnd = nextActArrAt ?: nextSchedArrAt
        if (current.status != FlightStatus.CANCELLED) {
            val candidate = ActivityInterval(
                ActivityId(flightId.toString()),
                UserId(userId.toString()),
                ActivityKind.FLIGHT,
                if (current.status == FlightStatus.PLANNED || current.status == FlightStatus.UNCONFIRMED) ActivityStatus.PLANNED else ActivityStatus.COMPLETED,
                TemporalRange(effectiveStart.toEpochMilli(), effectiveEnd.toEpochMilli())
            )
            val conflicts = TimelineValidator.findUnexplainedOverlaps(
                candidate,
                flightRepository.findActiveTimelineIntervals(userId).filterNot { it.id.value == flightId.toString() },
                flightRepository.findRelationsForUser(userId)
            )
            if (conflicts.isNotEmpty()) {
                throw ConflictException("Applying the proposed time zone alignment overlaps another activity in your timeline.")
            }
        }

        jdbc.update(
            """UPDATE activity
               SET occupied_start_at = ?, occupied_end_at = ?, row_version = row_version + 1, updated_at = now()
               WHERE id = ? AND user_id = ? AND row_version = ?""".trimIndent(),
            if (current.status == FlightStatus.CANCELLED) null else Timestamp.from(effectiveStart),
            if (current.status == FlightStatus.CANCELLED) null else Timestamp.from(effectiveEnd),
            flightId, userId, current.rowVersion
        ).also { if (it != 1) throw ConflictException("Flight changed on another device. Refresh before resolving.") }

        jdbc.update(
            """UPDATE flight_activity
               SET scheduled_departure_local = COALESCE(?, scheduled_departure_local),
                   scheduled_departure_zone = COALESCE(?, scheduled_departure_zone),
                   scheduled_departure_offset = COALESCE(?, scheduled_departure_offset),
                   scheduled_departure_at = COALESCE(?, scheduled_departure_at),
                   scheduled_arrival_local = COALESCE(?, scheduled_arrival_local),
                   scheduled_arrival_zone = COALESCE(?, scheduled_arrival_zone),
                   scheduled_arrival_offset = COALESCE(?, scheduled_arrival_offset),
                   scheduled_arrival_at = COALESCE(?, scheduled_arrival_at),
                   actual_departure_local = COALESCE(?, actual_departure_local),
                   actual_departure_zone = COALESCE(?, actual_departure_zone),
                   actual_departure_offset = COALESCE(?, actual_departure_offset),
                   actual_departure_at = COALESCE(?, actual_departure_at),
                   actual_arrival_local = COALESCE(?, actual_arrival_local),
                   actual_arrival_zone = COALESCE(?, actual_arrival_zone),
                   actual_arrival_offset = COALESCE(?, actual_arrival_offset),
                   actual_arrival_at = COALESCE(?, actual_arrival_at),
                   actual_departure_source = CASE WHEN ? THEN 'MANUAL_USER' ELSE actual_departure_source END,
                   actual_arrival_source = CASE WHEN ? THEN 'MANUAL_USER' ELSE actual_arrival_source END,
                   manual_correction_at = now()
               WHERE activity_id = ? AND user_id = ?""".trimIndent(),
            resolvedSchedDep?.localDateTime, resolvedSchedDep?.zoneId?.id, resolvedSchedDep?.offset?.id, resolvedSchedDep?.instant?.let(Timestamp::from),
            resolvedSchedArr?.localDateTime, resolvedSchedArr?.zoneId?.id, resolvedSchedArr?.offset?.id, resolvedSchedArr?.instant?.let(Timestamp::from),
            resolvedActDep?.localDateTime, resolvedActDep?.zoneId?.id, resolvedActDep?.offset?.id, resolvedActDep?.instant?.let(Timestamp::from),
            resolvedActArr?.localDateTime, resolvedActArr?.zoneId?.id, resolvedActArr?.offset?.id, resolvedActArr?.instant?.let(Timestamp::from),
            resolvedActDep != null, resolvedActArr != null,
            flightId, userId
        )

        val previous = mapOf(
            "scheduledDepartureZone" to current.schedDepZone,
            "scheduledArrivalZone" to current.schedArrZone,
            "actualDepartureZone" to current.actDepZone,
            "actualArrivalZone" to current.actArrZone
        )
        val changed = linkedMapOf<String, Any?>()
        if (resolvedSchedDep != null) changed["scheduledDepartureZone"] = resolvedSchedDep.zoneId.id
        if (resolvedSchedArr != null) changed["scheduledArrivalZone"] = resolvedSchedArr.zoneId.id
        if (resolvedActDep != null) changed["actualDepartureZone"] = resolvedActDep.zoneId.id
        if (resolvedActArr != null) changed["actualArrivalZone"] = resolvedActArr.zoneId.id
        jdbc.update(
            """INSERT INTO flight_change_audit(id, user_id, activity_id, change_source, changed_fields, previous_values, new_values)
               VALUES (?, ?, ?, 'MANUAL_USER', ?::jsonb, ?::jsonb, ?::jsonb)""".trimIndent(),
            UUID.randomUUID(), userId, flightId,
            objectMapper.writeValueAsString(changed.keys),
            objectMapper.writeValueAsString(previous),
            objectMapper.writeValueAsString(changed)
        )
    }

    private fun loadFlightsForEvaluation(userId: UUID): List<FlightQualityFlightInput> = jdbc.query(
        """SELECT a.id, f.flight_number, f.flight_status,
                  f.scheduled_departure_local, f.scheduled_departure_zone, f.scheduled_departure_offset, f.scheduled_departure_at,
                  f.scheduled_arrival_local, f.scheduled_arrival_zone, f.scheduled_arrival_offset, f.scheduled_arrival_at,
                  f.actual_departure_local, f.actual_departure_zone, f.actual_departure_offset, f.actual_departure_at,
                  f.actual_arrival_local, f.actual_arrival_zone, f.actual_arrival_offset, f.actual_arrival_at,
                  o.current_iata_code AS origin_iata, o.timezone_id AS origin_tz, o.latitude AS origin_lat, o.longitude AS origin_lon, og.lifecycle_status AS origin_status,
                  d.current_iata_code AS dest_iata, d.timezone_id AS dest_tz, d.latitude AS dest_lat, d.longitude AS dest_lon, dg.lifecycle_status AS dest_status,
                  ad.current_iata_code AS act_dest_iata, ad.timezone_id AS act_dest_tz, ad.latitude AS act_dest_lat, ad.longitude AS act_dest_lon, adg.lifecycle_status AS act_dest_status
           FROM activity a
           JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
           JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
           JOIN geo_entity og ON og.id = o.geo_entity_id
           JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id
           JOIN geo_entity dg ON dg.id = d.geo_entity_id
           LEFT JOIN airport_detail ad ON ad.geo_entity_id = f.actual_destination_airport_id
           LEFT JOIN geo_entity adg ON adg.id = ad.geo_entity_id
           WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
        { rs, _ ->
            val schedDepLocal = rs.getObject("scheduled_departure_local", LocalDateTime::class.java)
            val schedDepZone = rs.getString("scheduled_departure_zone")
            val schedDep = QualityMomentSnapshot(
                localDateTime = schedDepLocal.toString(),
                timeZoneId = schedDepZone,
                utcOffset = rs.getString("scheduled_departure_offset"),
                epochMillis = rs.getTimestamp("scheduled_departure_at").toInstant().toEpochMilli()
            )
            val schedArrLocal = rs.getObject("scheduled_arrival_local", LocalDateTime::class.java)
            val schedArrZone = rs.getString("scheduled_arrival_zone")
            val schedArr = QualityMomentSnapshot(
                localDateTime = schedArrLocal.toString(),
                timeZoneId = schedArrZone,
                utcOffset = rs.getString("scheduled_arrival_offset"),
                epochMillis = rs.getTimestamp("scheduled_arrival_at").toInstant().toEpochMilli()
            )
            val actDepLocal = rs.getObject("actual_departure_local", LocalDateTime::class.java)
            val actDep = actDepLocal?.let {
                QualityMomentSnapshot(
                    localDateTime = it.toString(),
                    timeZoneId = rs.getString("actual_departure_zone"),
                    utcOffset = rs.getString("actual_departure_offset"),
                    epochMillis = rs.getTimestamp("actual_departure_at").toInstant().toEpochMilli()
                )
            }
            val actArrLocal = rs.getObject("actual_arrival_local", LocalDateTime::class.java)
            val actArr = actArrLocal?.let {
                QualityMomentSnapshot(
                    localDateTime = it.toString(),
                    timeZoneId = rs.getString("actual_arrival_zone"),
                    utcOffset = rs.getString("actual_arrival_offset"),
                    epochMillis = rs.getTimestamp("actual_arrival_at").toInstant().toEpochMilli()
                )
            }
            val origin = airportSnapshot(rs, "origin")
            val destination = airportSnapshot(rs, "dest")
            val actualDestination = rs.getString("act_dest_status")?.let { airportSnapshot(rs, "act_dest") }
            val status = rs.getString("flight_status")
            val effDest = if (status == "DIVERTED" && actualDestination != null) actualDestination else destination
            val effDepLocal = actDepLocal ?: schedDepLocal
            val effDepZone = actDep?.timeZoneId ?: schedDepZone
            val effArrLocal = actArrLocal ?: schedArrLocal
            val effArrZone = actArr?.timeZoneId ?: schedArrZone

            val proposedDep = resolveAlignedMoment(effDepLocal, effDepZone, origin.timeZoneId)
            val proposedArr = resolveAlignedMoment(effArrLocal, effArrZone, effDest.timeZoneId)
            val finalStart = proposedDep?.epochMillis ?: (actDep ?: schedDep).epochMillis
            val finalEnd = proposedArr?.epochMillis ?: (actArr ?: schedArr).epochMillis
            val proposalsValidOrder = finalStart < finalEnd

            FlightQualityFlightInput(
                flightId = rs.getObject("id", UUID::class.java).toString(),
                flightNumber = rs.getString("flight_number"),
                status = status,
                origin = origin,
                destination = destination,
                actualDestination = actualDestination,
                scheduledDeparture = schedDep,
                scheduledArrival = schedArr,
                actualDeparture = actDep,
                actualArrival = actArr,
                departureDstAmbiguous = isDstAmbiguous(effDepLocal, effDepZone),
                arrivalDstAmbiguous = isDstAmbiguous(effArrLocal, effArrZone),
                departureZoneIsAirportAlias = isZoneAlias(effDepZone, origin.timeZoneId),
                arrivalZoneIsAirportAlias = isZoneAlias(effArrZone, effDest.timeZoneId),
                proposedAlignedDeparture = if (proposalsValidOrder) proposedDep else null,
                proposedAlignedArrival = if (proposalsValidOrder) proposedArr else null
            )
        },
        userId
    )

    private fun loadInvalidCsvRowsForEvaluation(userId: UUID): List<FlightQualityCsvRowInput> = jdbc.query(
        """SELECT r.batch_id, r.row_number, r.row_state, r.flight_number, r.origin_iata, r.destination_iata, r.issues::text AS issues
           FROM csv_import_row r
           JOIN csv_import_batch b ON b.id = r.batch_id
           WHERE b.user_id = ? AND b.status <> 'COMMITTED' AND r.row_state = 'INVALID'
             AND b.id = (SELECT l.id FROM csv_import_batch l WHERE l.user_id = b.user_id ORDER BY l.created_at DESC LIMIT 1)""".trimIndent(),
        { rs, _ ->
            val issues: List<CsvImportIssue> = objectMapper.readValue(
                rs.getString("issues"),
                objectMapper.typeFactory.constructCollectionType(List::class.java, CsvImportIssue::class.java)
            )
            FlightQualityCsvRowInput(
                batchId = rs.getObject("batch_id", UUID::class.java).toString(),
                rowNumber = rs.getInt("row_number"),
                rowState = rs.getString("row_state"),
                flightNumber = rs.getString("flight_number"),
                originIata = rs.getString("origin_iata")?.trim(),
                destinationIata = rs.getString("destination_iata")?.trim(),
                issueCodes = issues.map { it.code }.toSet()
            )
        },
        userId
    )

    private fun loadUserIssues(userId: UUID, status: FlightQualityIssueStatus?, rule: FlightQualityRuleId?): List<FlightQualityIssueView> {
        val sql = StringBuilder(selectIssuesSql()).append(" WHERE q.user_id = ?")
        val args = mutableListOf<Any>(userId)
        status?.let { sql.append(" AND q.status = ?"); args += it.name }
        rule?.let { sql.append(" AND q.rule_id = ?"); args += it.name }
        sql.append(" ORDER BY CASE q.status WHEN 'OPEN' THEN 0 WHEN 'DISMISSED' THEN 1 ELSE 2 END, CASE q.severity WHEN 'HIGH' THEN 0 ELSE 1 END, q.created_at DESC")
        return jdbc.query(sql.toString(), { rs, _ -> mapIssueView(rs) }, *args.toTypedArray())
    }

    private fun loadIssueById(userId: UUID, issueId: UUID): FlightQualityIssueView = jdbc.query(
        selectIssuesSql() + " WHERE q.id = ? AND q.user_id = ?",
        { rs, _ -> mapIssueView(rs) },
        issueId, userId
    ).firstOrNull() ?: throw NotFoundException("Quality issue was not found")

    private fun lockIssue(userId: UUID, issueId: UUID): LockedIssue = jdbc.query(
        """SELECT id, rule_id, target_key, status, target_kind, flight_activity_id, csv_batch_id, csv_row_number, proposed_correction::text AS proposed_correction
           FROM flight_quality_issue
           WHERE id = ? AND user_id = ?
           FOR UPDATE""".trimIndent(),
        { rs, _ ->
            val proposalText = rs.getString("proposed_correction")
            LockedIssue(
                id = rs.getObject("id", UUID::class.java),
                ruleId = rs.getString("rule_id"),
                targetKey = rs.getString("target_key"),
                status = rs.getString("status"),
                targetKind = rs.getString("target_kind"),
                flightId = rs.getObject("flight_activity_id", UUID::class.java),
                csvBatchId = rs.getObject("csv_batch_id", UUID::class.java),
                csvRowNumber = rs.getObject("csv_row_number") as Int?,
                proposedCorrection = proposalText?.let { objectMapper.readValue(it, ProposedCorrectionView::class.java) }
            )
        },
        issueId, userId
    ).firstOrNull() ?: throw NotFoundException("Quality issue was not found")

    private fun selectIssuesSql() = """
        SELECT q.id, q.rule_id, q.severity, q.status, q.target_kind,
               q.flight_activity_id, q.csv_batch_id, q.csv_row_number,
               q.detail_code, q.detail_args::text AS detail_args,
               q.proposed_correction::text AS proposed_correction,
               q.resolution_action, q.dismiss_reason,
               q.created_at, q.updated_at, q.resolved_at, q.dismissed_at,
               COALESCE(f.flight_number, r.flight_number) AS flight_number,
               COALESCE(o.current_iata_code, r.origin_iata) AS origin_iata,
               COALESCE(d.current_iata_code, r.destination_iata) AS destination_iata,
               COALESCE(f.scheduled_departure_local, r.departure_local) AS departure_local
        FROM flight_quality_issue q
        LEFT JOIN flight_activity f ON f.activity_id = q.flight_activity_id
        LEFT JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
        LEFT JOIN airport_detail d ON d.geo_entity_id = f.destination_airport_id
        LEFT JOIN csv_import_row r ON r.batch_id = q.csv_batch_id AND r.row_number = q.csv_row_number
    """.trimIndent()

    private fun mapIssueView(rs: ResultSet): FlightQualityIssueView {
        val args: List<String> = objectMapper.readValue(
            rs.getString("detail_args"),
            objectMapper.typeFactory.constructCollectionType(List::class.java, String::class.java)
        )
        val proposalText = rs.getString("proposed_correction")
        val proposal = proposalText?.let { objectMapper.readValue(it, ProposedCorrectionView::class.java) }
        return FlightQualityIssueView(
            id = rs.getObject("id", UUID::class.java),
            ruleId = rs.getString("rule_id"),
            severity = rs.getString("severity"),
            status = rs.getString("status"),
            targetKind = rs.getString("target_kind"),
            flightId = rs.getObject("flight_activity_id", UUID::class.java),
            csvBatchId = rs.getObject("csv_batch_id", UUID::class.java),
            csvRowNumber = rs.getObject("csv_row_number") as Int?,
            flightNumber = rs.getString("flight_number"),
            originIata = rs.getString("origin_iata")?.trim(),
            destinationIata = rs.getString("destination_iata")?.trim(),
            departureLocal = rs.getObject("departure_local", LocalDateTime::class.java)?.toString(),
            detailCode = rs.getString("detail_code"),
            detailArgs = args,
            proposedCorrection = proposal,
            resolutionAction = rs.getString("resolution_action"),
            dismissReason = rs.getString("dismiss_reason"),
            createdAt = rs.getTimestamp("created_at").toInstant(),
            updatedAt = rs.getTimestamp("updated_at").toInstant(),
            resolvedAt = rs.getTimestamp("resolved_at")?.toInstant(),
            dismissedAt = rs.getTimestamp("dismissed_at")?.toInstant()
        )
    }

    private fun airportSnapshot(rs: ResultSet, prefix: String): QualityAirportSnapshot {
        val lat = rs.getObject("${prefix}_lat")?.let { (it as Number).toDouble() }
        val lon = rs.getObject("${prefix}_lon")?.let { (it as Number).toDouble() }
        val coords = if (lat != null && lon != null) GeoCoordinate(lat, lon) else null
        return QualityAirportSnapshot(
            iataCode = rs.getString("${prefix}_iata")?.trim(),
            timeZoneId = rs.getString("${prefix}_tz")?.trim()?.takeIf(String::isNotBlank),
            coordinates = coords,
            lifecycleStatus = rs.getString("${prefix}_status") ?: "ACTIVE"
        )
    }

    /** Two distinct zone ids with identical rules (e.g. Europe/Kiev and Europe/Kyiv) are the same zone for quality purposes. */
    private fun isZoneAlias(zoneId: String, airportZone: String?): Boolean = airportZone != null && zoneId != airportZone && runCatching {
        ZoneId.of(zoneId).rules == ZoneId.of(airportZone).rules
    }.getOrDefault(false)

    private fun isDstAmbiguous(local: LocalDateTime, zoneIdStr: String): Boolean = runCatching {
        ZoneId.of(zoneIdStr).rules.getValidOffsets(local).size > 1
    }.getOrDefault(false)

    private fun resolveAlignedMoment(local: LocalDateTime, currentZone: String, airportZone: String?): QualityMomentSnapshot? {
        if (airportZone == null || currentZone == airportZone || isZoneAlias(currentZone, airportZone)) return null
        return runCatching {
            val zone = ZoneId.of(airportZone)
            val offsets = zone.rules.getValidOffsets(local)
            if (offsets.size != 1) return null
            val resolved = FlightTime.resolve(local, zone, offsets.single())
            QualityMomentSnapshot(
                localDateTime = resolved.localDateTime.toString(),
                timeZoneId = resolved.zoneId.id,
                utcOffset = resolved.offset.id,
                epochMillis = resolved.instant.toEpochMilli()
            )
        }.getOrNull()
    }

    private fun ProposedFlightCorrectionSpec.toView() = ProposedCorrectionView(
        summaryCode = summaryCode,
        targetStatus = targetStatus,
        actualDeparture = actualDeparture?.toMomentInput(),
        actualArrival = actualArrival?.toMomentInput(),
        scheduledDeparture = scheduledDeparture?.toMomentInput(),
        scheduledArrival = scheduledArrival?.toMomentInput()
    )

    private fun QualityMomentSnapshot.toMomentInput() = FlightMomentInput(localDateTime, timeZoneId, utcOffset)

    private fun FlightMomentInput.toFlightTime(): FlightTime = FlightTime.resolve(
        LocalDateTime.parse(localDateTime),
        ZoneId.of(timeZoneId),
        ZoneOffset.of(utcOffset)
    )

    private fun parseStatusFilter(raw: String?): FlightQualityIssueStatus? {
        val value = raw?.trim()?.uppercase()?.takeIf(String::isNotBlank) ?: return FlightQualityIssueStatus.OPEN
        if (value == "ALL") return null
        return runCatching { FlightQualityIssueStatus.valueOf(value) }
            .getOrElse { throw IllegalArgumentException("Unsupported quality inbox status filter: $raw") }
    }

    private fun parseRuleFilter(raw: String?): FlightQualityRuleId? {
        val value = raw?.trim()?.uppercase()?.takeIf(String::isNotBlank) ?: return null
        return runCatching { FlightQualityRuleId.valueOf(value) }
            .getOrElse { throw IllegalArgumentException("Unsupported quality inbox rule filter: $raw") }
    }

    private data class StoredIssueSummary(
        val id: UUID,
        val ruleId: String,
        val targetKey: String,
        val status: String,
        val fingerprint: String,
        val resolutionAction: String?,
        val hasProposal: Boolean
    )

    private data class LockedIssue(
        val id: UUID,
        val ruleId: String,
        val targetKey: String,
        val status: String,
        val targetKind: String,
        val flightId: UUID?,
        val csvBatchId: UUID?,
        val csvRowNumber: Int?,
        val proposedCorrection: ProposedCorrectionView?
    )

    private data class CurrentFlightZoneRow(
        val rowVersion: Long,
        val status: FlightStatus,
        val schedDepZone: String,
        val schedDepOffset: String,
        val schedDepAt: Instant,
        val schedArrZone: String,
        val schedArrOffset: String,
        val schedArrAt: Instant,
        val actDepZone: String?,
        val actDepOffset: String?,
        val actDepAt: Instant?,
        val actArrZone: String?,
        val actArrOffset: String?,
        val actArrAt: Instant?
    )
}
