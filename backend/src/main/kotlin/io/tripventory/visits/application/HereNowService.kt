package io.tripventory.visits.application

import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.geography.infrastructure.jdbc.JdbcEntityCardExtras
import io.tripventory.privacy.application.LiveCollectibles
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.privacy.domain.LiveMomentRecordResult
import io.tripventory.shared.api.HereNowResponseDto
import io.tripventory.shared.api.LiveMomentOutcomeDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.consentKindOf
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

data class HereNowCommand(
    val placeId: UUID,
    val observedAt: Instant,
    val deviceZone: ZoneId,
    val clientMutationId: UUID,
)

/**
 * Live "I'm here now" capture (`POST /api/v1/live/here-now`, TV-1060).
 *
 * Creates or reuses the local-day `EXACT_DAY` visit through [VisitEpisodeService], then submits a live moment with
 * server-assigned origin [LiveOrigin.LIVE_HERE_NOW] in the same transaction. Never accepts coordinates or client origins.
 */
@Service
class HereNowService(
    private val jdbc: JdbcTemplate,
    private val visits: VisitEpisodeService,
    private val entityCardExtras: JdbcEntityCardExtras,
    private val liveMoments: LiveMomentRecorder,
    private val sharingCircles: SharingCircleService,
    private val collectibles: LiveCollectibles,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional
    fun capture(userId: UUID, command: HereNowCommand, acceptLanguage: String? = null): HereNowResponseDto {
        val place = loadPlace(CuratedSightCatalogLoader.currentId(command.placeId))
        if (place.lifecycleStatus != "ACTIVE") {
            throw ConflictException("Live check-in is available only for active attractions and visible cities.")
        }
        val kind = when (place.entityType) {
            "ATTRACTION" -> LiveMomentKind.AT_ATTRACTION
            "CITY" -> {
                val countryIds = countryAncestors(place.id)
                if (!entityCardExtras.isCuratedCity(place.id, place.canonicalName, countryIds)) {
                    throw ConflictException("Live check-in is available only for attractions and visible cities.")
                }
                LiveMomentKind.ARRIVED_CITY
            }
            else -> throw ConflictException("Live check-in is available only for attractions and visible cities.")
        }

        val processedAt = clock.instant()
        // A delayed retry must keep its original local day, even across midnight. Never let a
        // fast client clock fabricate a future visit; keep the raw observation for live policy.
        val processedDay = processedAt.atZone(command.deviceZone).toLocalDate()
        val nextLocalDay = processedDay.plusDays(1).atStartOfDay(command.deviceZone).toInstant()
        // Reject before saving: clamping a future observation across midnight could otherwise
        // create a second factual visit on the same mutation's retry after midnight.
        if (!command.observedAt.isBefore(nextLocalDay)) {
            throw ConflictException("Check your device's date and time, then try again.", "LIVE_CAPTURE_CLOCK_SKEW")
        }
        val localDate = minOf(command.observedAt, processedAt).atZone(command.deviceZone).toLocalDate()
        val before = collectibles.beforeWrite(userId)
        val visitResult = visits.createOrReuseExactDay(userId, place.id, localDate, provenanceKind = "LIVE_HERE_NOW")
        val visit = visitResult.episode

        val payload = if (kind == LiveMomentKind.AT_ATTRACTION) {
            LiveMomentPayload(cityEntityId = withinCityBoundaryParent(place.id))
        } else {
            LiveMomentPayload()
        }

        val event = LiveMomentRecordEvent(
            userId = userId,
            kind = kind,
            origin = LiveOrigin.LIVE_HERE_NOW,
            placeEntityId = place.id,
            sourceRef = visit.id.toString(),
            occurredAt = command.observedAt,
            observedAt = command.observedAt,
            processedAt = processedAt,
            confidence = LiveConfidence.USER_CONFIRMED,
            localDate = localDate,
            zoneId = command.deviceZone,
            payload = payload,
        )
        val recordResult = liveMoments.record(event)
        if (!visitResult.reused) collectibles.afterWrite(before, event)

        val momentOutcome = when (recordResult) {
            is LiveMomentRecordResult.Recorded -> LiveMomentOutcomeDto(
                momentId = recordResult.momentId.toString(),
                kind = kind.name,
                status = "RECORDED",
                visibleAt = recordResult.visibleAt.toString(),
                sharedWithCircles = sharingCircles.consentedCircleNames(userId, consentKindOf(kind), command.observedAt),
            )
            is LiveMomentRecordResult.Suppressed -> LiveMomentOutcomeDto(
                kind = kind.name,
                status = "SUPPRESSED",
                suppressionReason = recordResult.reason.name,
            )
        }

        val localizedName = visits.placeName(visit.geoEntityId, acceptLanguage ?: "en")
        return HereNowResponseDto(
            visit = VisitEpisodeDto(
                id = visit.id.toString(),
                activityId = visit.activityId.toString(),
                geoEntityId = visit.geoEntityId.toString(),
                placeName = localizedName,
                precision = visit.precision.name,
                startsOn = visit.startsOn?.toString(),
                endsOn = visit.endsOn?.toString(),
                stayGroupId = visit.stayGroupId?.toString(),
                parentEpisodeId = visit.parentEpisodeId?.toString(),
                source = visit.source.name,
                notes = visit.notes,
                rowVersion = visit.rowVersion,
            ),
            visitReused = visitResult.reused,
            moment = momentOutcome,
        )
    }

    private data class PlaceRow(
        val id: UUID,
        val entityType: String,
        val canonicalName: String,
        val lifecycleStatus: String,
    )

    private fun loadPlace(placeId: UUID): PlaceRow = jdbc.query(
        """SELECT id, entity_type, canonical_name, lifecycle_status
             FROM geo_entity
            WHERE id = ? AND lifecycle_status IN ('ACTIVE', 'HISTORICAL', 'CLOSED')""".trimIndent(),
        { rs, _ ->
            PlaceRow(
                id = rs.getObject("id", UUID::class.java),
                entityType = rs.getString("entity_type"),
                canonicalName = rs.getString("canonical_name"),
                lifecycleStatus = rs.getString("lifecycle_status"),
            )
        },
        placeId,
    ).firstOrNull() ?: throw NotFoundException("Place was not found in the canonical catalogue.")

    private fun withinCityBoundaryParent(attractionId: UUID): UUID? = jdbc.query(
        """SELECT r.parent_geo_entity_id
             FROM geo_entity_relationship r
             JOIN geo_entity p ON p.id = r.parent_geo_entity_id
            WHERE r.child_geo_entity_id = ?
              AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
              AND p.entity_type = 'CITY'
            ORDER BY p.canonical_name, p.id
            LIMIT 1""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) },
        attractionId,
    ).firstOrNull()

    private fun countryAncestors(entityId: UUID): List<UUID> = jdbc.query(
        """WITH RECURSIVE ancestors(id, depth) AS (
               SELECT r.parent_geo_entity_id, 1
                 FROM geo_entity_relationship r
                WHERE r.child_geo_entity_id = ?
               UNION
               SELECT r.parent_geo_entity_id, a.depth + 1
                 FROM geo_entity_relationship r
                 JOIN ancestors a ON r.child_geo_entity_id = a.id
                WHERE a.depth < 3
           )
           SELECT DISTINCT e.id
             FROM ancestors a
             JOIN geo_entity e ON e.id = a.id
            WHERE e.entity_type = 'TERRITORIAL_UNIT'""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) },
        entityId,
    )

}
