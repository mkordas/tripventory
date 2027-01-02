package io.tripventory.visits.application

import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.common.UserTimelineLock
import io.tripventory.geography.application.VisitProfileCatalogLoader
import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.autovisit.VisitPlaceFacts
import io.tripventory.visits.domain.GpsAutoVisitTrigger
import io.tripventory.visits.domain.GpsAutomaticReceipt
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import org.springframework.beans.factory.annotation.Value
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class AutoVisitConsentEpochCommand(
    val epochId: UUID,
    val epochRevision: Long,
    val standingForeground: Boolean,
    val backgroundStartedAt: Instant? = null,
    val backgroundEndsAt: Instant? = null,
    val revokedAt: Instant? = null,
)

@Service
class AutoVisitCommitService(
    private val jdbc: JdbcTemplate,
    private val visitProfiles: VisitProfileCatalogLoader,
    private val unesco: UnescoCatalogLoader,
    private val timelineLock: UserTimelineLock,
    @Value("\${tripventory.autovisit.auto-enabled:false}")
    private val autoVisitEnabled: Boolean = false,
) {
    @Transactional
    fun upsertConsentEpoch(userId: UUID, command: AutoVisitConsentEpochCommand) {
        require(command.epochRevision > 0) { "epochRevision must be positive" }
        if (command.backgroundStartedAt != null || command.backgroundEndsAt != null) {
            val start = requireNotNull(command.backgroundStartedAt) { "background interval needs a start" }
            val end = requireNotNull(command.backgroundEndsAt) { "background interval needs an end" }
            require(!end.isBefore(start)) { "background interval end must not precede start" }
        }
        // Match the lock taken by the automatic receipt transaction before validating consent.
        timelineLock.lockIfExists(userId)
        val current = latestEpochRevision(userId)
        if (command.epochRevision < current) throw ConflictException("Consent epoch revision cannot roll backward.")
        val revisionOwner = jdbc.query(
            "SELECT id FROM auto_visit_consent_epoch WHERE user_id = ? AND epoch_revision = ?",
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId, command.epochRevision,
        ).firstOrNull()
        if (revisionOwner != null && revisionOwner != command.epochId) {
            throw ConflictException("Consent revision is already assigned to a different epoch.")
        }
        val updated = jdbc.update(
            """INSERT INTO auto_visit_consent_epoch(
                   id, user_id, epoch_revision, standing_foreground,
                   background_started_at, background_ends_at, revoked_at)
               VALUES (?, ?, ?, ?, ?, ?, ?)
               ON CONFLICT (id) DO UPDATE SET
                   epoch_revision = EXCLUDED.epoch_revision,
                   standing_foreground = EXCLUDED.standing_foreground,
                   background_started_at = EXCLUDED.background_started_at,
                   background_ends_at = EXCLUDED.background_ends_at,
                   revoked_at = EXCLUDED.revoked_at
             WHERE auto_visit_consent_epoch.user_id = EXCLUDED.user_id
               AND auto_visit_consent_epoch.epoch_revision <= EXCLUDED.epoch_revision
               AND (
                 (auto_visit_consent_epoch.revoked_at IS NULL AND (
                   auto_visit_consent_epoch.epoch_revision < EXCLUDED.epoch_revision
                   OR EXCLUDED.revoked_at IS NOT NULL
                   OR (
                     auto_visit_consent_epoch.standing_foreground = EXCLUDED.standing_foreground
                     AND auto_visit_consent_epoch.background_started_at IS NOT DISTINCT FROM EXCLUDED.background_started_at
                     AND (
                       auto_visit_consent_epoch.background_ends_at IS NOT DISTINCT FROM EXCLUDED.background_ends_at
                       OR EXCLUDED.background_ends_at < auto_visit_consent_epoch.background_ends_at
                     )
                   )
                 ))
                 OR (
                   auto_visit_consent_epoch.epoch_revision = EXCLUDED.epoch_revision
                   AND auto_visit_consent_epoch.revoked_at = EXCLUDED.revoked_at
                   AND auto_visit_consent_epoch.standing_foreground = EXCLUDED.standing_foreground
                   AND auto_visit_consent_epoch.background_started_at IS NOT DISTINCT FROM EXCLUDED.background_started_at
                   AND auto_visit_consent_epoch.background_ends_at IS NOT DISTINCT FROM EXCLUDED.background_ends_at
                 )
               )""".trimIndent(),
            command.epochId,
            userId,
            command.epochRevision,
            command.standingForeground,
            command.backgroundStartedAt?.let { java.sql.Timestamp.from(it) },
            command.backgroundEndsAt?.let { java.sql.Timestamp.from(it) },
            command.revokedAt?.let { java.sql.Timestamp.from(it) },
        )
        if (updated != 1) throw ConflictException("Consent epoch is revoked, belongs to another account, or needs a newer revision.")
    }

    @Transactional
    fun tombstoneDetection(userId: UUID, detectionId: UUID, epochRevision: Long) {
        timelineLock.lockIfExists(userId)
        jdbc.update(
            """INSERT INTO auto_visit_detection_tombstone(user_id, detection_id, epoch_revision)
               VALUES (?, ?, ?)
               ON CONFLICT (user_id, detection_id) DO UPDATE
                 SET epoch_revision = GREATEST(auto_visit_detection_tombstone.epoch_revision, EXCLUDED.epoch_revision)""".trimIndent(),
            userId, detectionId, epochRevision
        )
    }

    fun validateReceipt(userId: UUID, geoEntityId: UUID, receipt: GpsAutomaticReceipt, now: Instant = Instant.now()) {
        if (!autoVisitEnabled) {
            throw ConflictException("Automatic visits are currently disabled until TV-825/TV-889 approval.")
        }
        require(receipt.independentFixCount >= MIN_INDEPENDENT_FIXES) { "Receipt needs at least $MIN_INDEPENDENT_FIXES independent fixes" }
        require(receipt.profileVersion.isNotBlank()) { "profileVersion is required" }
        require(receipt.zoneId.isNotBlank()) { "zoneId is required" }
        require(!receipt.lastFixAt.isBefore(receipt.firstFixAt)) { "lastFixAt must not precede firstFixAt" }
        require(!receipt.lastFixAt.isAfter(now) && !receipt.deviceCreatedAt.isAfter(now)) {
            "Receipt fix times and deviceCreatedAt must not be in the future"
        }
        require(receipt.worstAccuracyM > 0 && receipt.worstAccuracyM <= 200) { "worstAccuracyM is out of range" }
        require(Duration.between(receipt.lastFixAt, now) <= MAX_RECEIPT_AGE) {
            "Automatic visit receipts older than ${MAX_RECEIPT_AGE.toDays()} days cannot be awarded"
        }
        require(receipt.localDate == receipt.firstFixAt.atZone(ZoneId.of(receipt.zoneId)).toLocalDate()) {
            "localDate must match the first inside fix in zoneId"
        }
        if (tombstoned(userId, receipt.detectionId, receipt.consentEpochRevision)) {
            throw ConflictException("This automatic detection was reset and cannot be accepted again.")
        }
        val latestRevision = latestEpochRevision(userId)
        if (receipt.consentEpochRevision < latestRevision) {
            throw ConflictException("Consent was reset; this receipt cannot be awarded.")
        }
        val epoch = consentEpoch(userId, receipt.consentEpochId, receipt.consentEpochRevision)
            ?: throw ConflictException("Consent epoch is unknown or stale on this device.")
        validateConsentForInterval(epoch, receipt)
        validateProfile(geoEntityId, receipt)
    }

    @Transactional
    fun persistReceipt(userId: UUID, visitEpisodeId: UUID, geoEntityId: UUID, receipt: GpsAutomaticReceipt) {
        jdbc.update(
            """INSERT INTO auto_visit_receipt(
                   visit_episode_id, user_id, geo_entity_id, profile_version,
                   consent_epoch_id, consent_epoch_revision, first_fix_at, last_fix_at,
                   local_date, zone_id, independent_fix_count, worst_accuracy_m,
                   trigger_kind, detection_id, device_created_at)
               VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""".trimIndent(),
            visitEpisodeId, userId, geoEntityId, receipt.profileVersion,
            receipt.consentEpochId, receipt.consentEpochRevision,
            java.sql.Timestamp.from(receipt.firstFixAt), java.sql.Timestamp.from(receipt.lastFixAt),
            receipt.localDate, receipt.zoneId, receipt.independentFixCount, receipt.worstAccuracyM,
            receipt.trigger.name, receipt.detectionId, java.sql.Timestamp.from(receipt.deviceCreatedAt)
        )
    }

    fun findVisitIdByDetection(userId: UUID, detectionId: UUID): UUID? = jdbc.query(
        """SELECT visit_episode_id FROM auto_visit_receipt
             WHERE user_id = ? AND detection_id = ?
               AND EXISTS (
                 SELECT 1 FROM visit_episode v JOIN activity a ON a.id = v.activity_id
                  WHERE v.id = visit_episode_id AND v.user_id = ?
                    AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED')""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) }, userId, detectionId, userId
    ).firstOrNull()

    @Transactional
    fun recordSuppression(userId: UUID, geoEntityId: UUID, reason: String, visitEpisodeId: UUID? = null) {
        val next = (suppressionRevision(userId, geoEntityId) ?: 0L) + 1L
        jdbc.update(
            """INSERT INTO auto_visit_suppression(user_id, geo_entity_id, suppression_revision, reason, visit_episode_id, updated_at)
               VALUES (?, ?, ?, ?, ?, now())
               ON CONFLICT (user_id, geo_entity_id) DO UPDATE SET
                 suppression_revision = EXCLUDED.suppression_revision,
                 reason = EXCLUDED.reason,
                 visit_episode_id = EXCLUDED.visit_episode_id,
                 updated_at = now()""".trimIndent(),
            userId, geoEntityId, next, reason, visitEpisodeId
        )
    }

    fun suppressionBlocks(userId: UUID, geoEntityId: UUID): Boolean = suppressionRevision(userId, geoEntityId) != null

    private fun suppressionRevision(userId: UUID, geoEntityId: UUID): Long? = jdbc.query(
        "SELECT suppression_revision FROM auto_visit_suppression WHERE user_id = ? AND geo_entity_id = ?",
        { rs, _ -> rs.getLong(1) }, userId, geoEntityId
    ).firstOrNull()

    private fun tombstoned(userId: UUID, detectionId: UUID, epochRevision: Long): Boolean {
        val tomb = jdbc.query(
            """SELECT epoch_revision FROM auto_visit_detection_tombstone
                 WHERE user_id = ? AND detection_id = ?""".trimIndent(),
            { rs, _ -> rs.getLong(1) }, userId, detectionId
        ).firstOrNull() ?: return false
        return epochRevision <= tomb
    }

    private fun latestEpochRevision(userId: UUID): Long = jdbc.query(
        "SELECT COALESCE(MAX(epoch_revision), 0) FROM auto_visit_consent_epoch WHERE user_id = ?",
        { rs, _ -> rs.getLong(1) }, userId
    ).firstOrNull() ?: 0L

    private data class ConsentEpochRow(
        val standingForeground: Boolean,
        val backgroundStartedAt: Instant?,
        val backgroundEndsAt: Instant?,
        val revokedAt: Instant?,
    )

    private fun consentEpoch(userId: UUID, epochId: UUID, revision: Long): ConsentEpochRow? = jdbc.query(
        """SELECT standing_foreground, background_started_at, background_ends_at, revoked_at
             FROM auto_visit_consent_epoch
            WHERE user_id = ? AND id = ? AND epoch_revision = ?""".trimIndent(),
        { rs, _ ->
            ConsentEpochRow(
                rs.getBoolean("standing_foreground"),
                rs.getTimestamp("background_started_at")?.toInstant(),
                rs.getTimestamp("background_ends_at")?.toInstant(),
                rs.getTimestamp("revoked_at")?.toInstant(),
            )
        },
        userId, epochId, revision
    ).firstOrNull()

    private fun validateConsentForInterval(epoch: ConsentEpochRow, receipt: GpsAutomaticReceipt) {
        val intervalStart = receipt.firstFixAt
        val intervalEnd = receipt.lastFixAt
        // Explicit revocation cancels unsynced awards, unlike the normal end of Travel Mode.
        // Already committed detection IDs are replayed before validation in VisitEpisodeService.
        if (epoch.revokedAt != null) {
            throw ConflictException("This automatic-visit consent epoch has been revoked.")
        }
        when (receipt.trigger) {
            GpsAutoVisitTrigger.FOREGROUND ->
                if (!epoch.standingForeground) throw ConflictException("Foreground automatic visits are not enabled for this consent epoch.")
            GpsAutoVisitTrigger.GEOFENCE -> {
                val bgStart = epoch.backgroundStartedAt ?: throw ConflictException("Background Travel Mode is not active for this receipt.")
                val bgEnd = epoch.backgroundEndsAt ?: throw ConflictException("Background Travel Mode is not active for this receipt.")
                if (intervalStart.isBefore(bgStart) || intervalEnd.isAfter(bgEnd)) {
                    throw ConflictException("Capture interval must lie entirely inside the background consent interval.")
                }
            }
            GpsAutoVisitTrigger.TRIP_RECORDING -> { /* trip recording consent is modeled separately on device */ }
        }
    }

    private fun validateProfile(geoEntityId: UUID, receipt: GpsAutomaticReceipt) {
        val bundle = visitProfiles.bundle
        require(receipt.profileVersion == bundle.version) { "profileVersion does not match the approved catalogue bundle" }
        val facts = placeFacts(geoEntityId)
        val resolved = bundle.resolve(facts)
        if (resolved.mode != AutoVisitMode.AUTO) {
            throw ConflictException("This place is not eligible for automatic visits under the reviewed profile.")
        }
        val dwellSeconds = resolved.dwellSeconds.toLong()
        val dwell = Duration.between(receipt.firstFixAt, receipt.lastFixAt)
        if (dwell < Duration.ofSeconds(dwellSeconds)) {
            throw ConflictException("Receipt dwell is shorter than the reviewed profile requires.")
        }
        if (receipt.worstAccuracyM > resolved.maxAccuracyM) {
            throw ConflictException("Receipt accuracy is worse than the reviewed profile allows.")
        }
    }

    /** Same reviewed facts as the point's catalogue entry, read at commit time, never from client claims. */
    private fun placeFacts(geoEntityId: UUID): VisitPlaceFacts = jdbc.query(
        """SELECT e.lifecycle_status, pd.category_code, pd.unesco_ref,
                  (SELECT COUNT(*)::int
                     FROM geo_entity_geometry g
                    WHERE g.geo_entity_id = e.id AND g.geometry_role = 'COMPONENT_POINT'
                      AND g.source_code = 'UNESCO_WHC' AND NOT ST_IsEmpty(g.geom)) AS component_count,
                  (SELECT COUNT(DISTINCT r.parent_geo_entity_id)::int
                     FROM geo_entity_relationship r
                     JOIN geo_entity country ON country.id = r.parent_geo_entity_id
                     JOIN territorial_unit_detail tud ON tud.geo_entity_id = country.id
                    WHERE r.child_geo_entity_id IN (
                          e.id, (SELECT city_rel.parent_geo_entity_id
                                   FROM geo_entity_relationship city_rel
                                   JOIN geo_entity city ON city.id = city_rel.parent_geo_entity_id
                                  WHERE city_rel.child_geo_entity_id = e.id
                                    AND city_rel.relationship_type = 'WITHIN_CITY_BOUNDARY'
                                    AND city.entity_type = 'CITY'
                                  ORDER BY city_rel.parent_geo_entity_id LIMIT 1))
                      AND country.entity_type = 'TERRITORIAL_UNIT'
                      AND tud.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')
                      AND r.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')) AS country_count
             FROM geo_entity e
             LEFT JOIN place_detail pd ON pd.geo_entity_id = e.id
            WHERE e.id = ? AND e.entity_type = 'ATTRACTION'""".trimIndent(),
        { rs, _ ->
            VisitPlaceFacts(
                geoEntityId = geoEntityId.toString(),
                lifecycleStatus = rs.getString("lifecycle_status"),
                categoryCode = rs.getString("category_code"),
                unescoKind = rs.getString("unesco_ref")?.let { unesco.kindsByRef[it]?.name },
                countryCount = rs.getInt("country_count"),
                componentCount = rs.getInt("component_count"),
            )
        },
        geoEntityId,
    ).firstOrNull() ?: throw NotFoundException("Attraction was not found in the canonical catalogue")

    companion object {
        val MAX_RECEIPT_AGE: Duration = Duration.ofDays(14)
        const val MIN_INDEPENDENT_FIXES = 3
    }
}