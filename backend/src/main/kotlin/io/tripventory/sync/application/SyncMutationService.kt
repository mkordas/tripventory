package io.tripventory.sync.application

import io.tripventory.shared.api.WantMutationResultDto

import io.tripventory.activities.application.ActivityTrashService
import io.tripventory.aviation.api.FlightCorrectionRequest
import io.tripventory.aviation.api.ManualFlightBody
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.common.ConflictException
import io.tripventory.collections.application.CollectionService
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.explore.application.ExploreService
import io.tripventory.roadtrips.application.HistoricalCityStopInput
import io.tripventory.shared.api.WantAction
import io.tripventory.shared.api.WantMutationDto
import io.tripventory.shared.domain.TravelMode
import io.tripventory.visits.application.UpdateVisitCommand
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.TrackPointInput
import java.time.Instant
import io.tripventory.visits.application.AutoVisitCommitService
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import org.springframework.jdbc.core.JdbcTemplate
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

data class SyncMutationCommand(
    val clientMutationId: UUID,
    val mutationType: String,
    val flightId: UUID? = null,
    val providerCode: String? = null,
    val candidateId: String? = null,
    val flightCorrection: FlightCorrectionRequest? = null,
    val manualFlight: ManualFlightBody? = null,
    val visit: SyncVisitPayload? = null,
    val roadTripTrackAppend: SyncRoadTripTrackPayload? = null,
    val countryPreferences: SyncCountryPreferencesPayload? = null,
    val tripHistoricalUpsert: SyncTripUpsertPayload? = null,
    val visitUpdate: SyncVisitUpdatePayload? = null,
    val activitySoftDelete: SyncActivitySoftDeletePayload? = null,
    val activityRestore: SyncActivityRestorePayload? = null,
    val collectionMember: SyncCollectionMemberPayload? = null,
    val wantMutation: SyncWantMutationPayload? = null,
    val autoVisitConsent: io.tripventory.visits.api.AutoVisitConsentEpochRequest? = null,
    val countryMemory: io.tripventory.intelligence.application.CountryMemoryCommand? = null,
    val manualMarking: Boolean? = null,
    val requireManualVisitFingerprint: Boolean = false,
)
data class SyncTripUpsertPayload(
    /** null creates a trip, otherwise the historical trip is replaced. */
    val tripId: UUID? = null,
    val title: String? = null,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val startTime: LocalTime? = null,
    val endTime: LocalTime? = null,
    val timeZoneId: String? = null,
    val travelMode: String = "CAR",
    val notes: String? = null,
    val cityStops: List<SyncTripCityStop> = emptyList(),
    val expectedRowVersion: Long? = null
)
data class SyncTripCityStop(
    val geoEntityId: UUID,
    val arrivalOn: LocalDate? = null,
    val departureOn: LocalDate? = null,
    val note: String? = null,
    val transit: Boolean = false,
    val stopId: UUID? = null,
    val visitTargetId: UUID? = null
)
data class SyncVisitUpdatePayload(
    val visitId: UUID,
    /** Only orders the mutation inside its ENTITY stream on the client. */
    val geoEntityId: UUID? = null,
    val rowVersion: Long,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val notes: String? = null
)
data class SyncActivitySoftDeletePayload(
    val activityId: UUID,
    val geoEntityId: UUID? = null,
    val evidenceId: UUID? = null
)
data class SyncActivityRestorePayload(
    val activityId: UUID,
    val geoEntityId: UUID? = null,
    val evidenceId: UUID? = null
)
data class SyncCollectionMemberPayload(val collectionId: UUID, val geoEntityId: UUID, val member: Boolean)
data class SyncWantMutationPayload(
    val geoEntityId: UUID,
    val expectedIntentRevision: String,
    val action: WantAction,
    val episodeId: UUID? = null,
    val evidenceId: UUID? = null,
    val clientOccurredAt: String? = null,
    val dependsOnMutationId: String? = null
)
data class SyncRoadTripTrackPayload(
    val tripId: UUID,
    val points: List<SyncRoadTripTrackPoint>
)
data class SyncRoadTripTrackPoint(
    val clientSampleId: UUID,
    val sequenceNo: Long,
    val recordedAt: Instant,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Double,
    val altitudeMeters: Double? = null,
    val speedMetersPerSecond: Double? = null,
    val headingDegrees: Double? = null
)
data class SyncVisitPayload(
    val geoEntityId: UUID,
    val precision: VisitDatePrecision,
    val startsOn: LocalDate? = null,
    val endsOn: LocalDate? = null,
    val stayGroupId: UUID? = null,
    val parentEpisodeId: UUID? = null,
    val notes: String? = null,
    val countryGeoEntityIds: List<UUID>? = null,
    val firstVisitOnly: Boolean = false,
    val source: VisitSource = VisitSource.MANUAL_USER,
    val autoVisitReceipt: io.tripventory.visits.domain.GpsAutomaticReceipt? = null,
)
data class SyncCountryPreferencesPayload(
    val includedCategoryCodes: Set<String>,
    val countWesternSaharaCityVisits: Boolean? = null,
    val countIntegralOverseasInSovereign: Boolean? = null,
    val transitThresholdMinutes: Int? = null,
    val allowManualCountryMarking: Boolean? = null
)

@Service
class SyncMutationService(
    private val jdbc: JdbcTemplate,
    private val corrections: FlightCorrectionService,
    private val flightSelection: FlightSelectionService,
    private val manualFlights: ManualFlightService,
    private val visits: VisitEpisodeService,
    private val autoVisits: AutoVisitCommitService,
    private val roadTrips: RoadTripService,
    private val countries: CountryCatalogService,
    private val memories: io.tripventory.intelligence.application.CountryMemorySync,
    private val collections: CollectionService,
    private val activityTrash: ActivityTrashService,
    private val explore: ExploreService,
    private val timelineLock: io.tripventory.common.UserTimelineLock,
    private val objectMapper: ObjectMapper
) {
    /**
     * Reserve-and-lock the unique client mutation key before applying the edit. A concurrent retry
     * blocks on the unique row and then receives the first committed response, not a second write.
     */
    @Transactional
    fun apply(userId: UUID, command: SyncMutationCommand, onNewActualManualFlight: () -> Unit = {}): JsonNode {
        require(
            command.mutationType in setOf(
                "FLIGHT_SELECT",
                "FLIGHT_MANUAL_CREATE",
                "FLIGHT_MANUAL_CORRECTION",
                "VISIT_CREATE",
                "ROAD_TRIP_TRACK_APPEND",
                "COUNTRY_PREFERENCES_UPDATE",
                "COUNTRY_MEMORY",
                "COUNTRY_MANUAL_MARKING",
                "TRIP_HISTORICAL_UPSERT",
                "VISIT_UPDATE",
                "ACTIVITY_SOFT_DELETE",
                "ACTIVITY_RESTORE",
                "COLLECTION_MEMBER_TOGGLE",
                "WANT_MUTATE",
                "AUTO_VISIT_CONSENT_UPSERT",
            )
        ) { "Unsupported offline mutation type" }
        val id = UUID.randomUUID()
        jdbc.update(
            """INSERT INTO sync_mutation(id, user_id, client_mutation_id, mutation_type, response_body)
               VALUES (?, ?, ?, ?, '{}'::jsonb) ON CONFLICT (user_id, client_mutation_id) DO NOTHING""".trimIndent(),
            id, userId, command.clientMutationId, command.mutationType
        )
        val reserved = jdbc.query(
            "SELECT id, mutation_type, response_body::text AS response_body FROM sync_mutation WHERE user_id = ? AND client_mutation_id = ? FOR UPDATE",
            { rs, _ -> Triple(rs.getObject("id", UUID::class.java), rs.getString("mutation_type"), rs.getString("response_body")) },
            userId, command.clientMutationId
        ).firstOrNull() ?: error("Idempotency row was not persisted")
        if (reserved.second != command.mutationType) throw ConflictException("This client mutation ID was already used for a different edit")
        val manualFingerprint = command.visit?.takeIf {
            command.mutationType == "VISIT_CREATE" && it.source == VisitSource.MANUAL_USER && it.autoVisitReceipt == null
        }?.let { visit ->
            // Fixed schema and field order; countries are a set but duplicate invalid input is not normalized away.
            val bytes = objectMapper.writeValueAsBytes(listOf("manual-visit-v1", visit.geoEntityId.toString(), visit.precision.name,
                visit.startsOn?.toString(), visit.endsOn?.toString(), visit.stayGroupId?.toString(), visit.parentEpisodeId?.toString(),
                visit.notes, visit.countryGeoEntityIds?.map(UUID::toString)?.sorted(), visit.firstVisitOnly))
            java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes))
        }
        if (reserved.third.trim() != "{}") {
            if (command.mutationType == "VISIT_CREATE") {
                val prior = objectMapper.readTree(reserved.third).get("manualRequestFingerprint")?.asString()
                if ((prior != null && prior != manualFingerprint) || (command.requireManualVisitFingerprint && prior == null)) {
                    throw ConflictException("This visit mutation ID belongs to another or unverified request")
                }
            }
            if (command.mutationType == "WANT_MUTATE") {
                val w = command.wantMutation ?: throw IllegalArgumentException("wantMutation payload is required")
                val result = explore.mutate(
                    userId,
                    w.geoEntityId,
                    WantMutationDto(
                        operationId = command.clientMutationId.toString(),
                        expectedIntentRevision = w.expectedIntentRevision,
                        action = w.action,
                        episodeId = w.episodeId?.toString(),
                        evidenceId = w.evidenceId?.toString(),
                        clientOccurredAt = w.clientOccurredAt,
                    ),
                    includeUndoContext = true,
                )
                return objectMapper.readTree(objectMapper.writeValueAsString(result))
            }
            return objectMapper.readTree(reserved.third)
        }

        var newActualManualFlight = false
        val (response, activityId) = when (command.mutationType) {
            "FLIGHT_SELECT" -> {
                val providerCode = command.providerCode ?: throw IllegalArgumentException("providerCode is required for flight selection")
                val candidateId = command.candidateId ?: throw IllegalArgumentException("candidateId is required for flight selection")
                val saved = flightSelection.select(userId, providerCode, candidateId)
                mapOf("id" to saved.id, "status" to saved.status.name, "flightNumber" to saved.candidate.flightNumber) to saved.id
            }
            "FLIGHT_MANUAL_CREATE" -> {
                val body = command.manualFlight ?: throw IllegalArgumentException("manualFlight is required for a manual flight")
                val saved = manualFlights.create(userId, body.toCommand(command.clientMutationId))
                newActualManualFlight = saved.created && saved.status.name == "COMPLETED"
                mapOf("id" to saved.id, "status" to saved.status.name, "flightNumber" to saved.flightNumber) to saved.id
            }
            "FLIGHT_MANUAL_CORRECTION" -> {
                val flightId = command.flightId ?: throw IllegalArgumentException("flightId is required for a flight correction")
                val correction = command.flightCorrection ?: throw IllegalArgumentException("flightCorrection is required")
                val result = corrections.correct(userId, flightId, correction.toCommand())
                result to flightId
            }
            "AUTO_VISIT_CONSENT_UPSERT" -> {
                val consent = command.autoVisitConsent ?: throw IllegalArgumentException("autoVisitConsent payload is required")
                autoVisits.upsertConsentEpoch(userId, consent.toCommand())
                mapOf("accepted" to true) to null
            }
            "VISIT_CREATE" -> {
                val visit = command.visit ?: throw IllegalArgumentException("visit payload is required")
                val created = visits.create(userId, CreateVisitCommand(
                    visit.geoEntityId, visit.precision, visit.startsOn, visit.endsOn, visit.stayGroupId,
                    visit.parentEpisodeId, visit.notes, visit.source,
                    visit.countryGeoEntityIds, visit.firstVisitOnly, visit.autoVisitReceipt
                ))
                mapOf(
                    "id" to created.id,
                    "activityId" to created.activityId,
                    "geoEntityId" to created.geoEntityId,
                    "precision" to created.precision.name,
                    "startsOn" to created.startsOn?.toString(),
                    "endsOn" to created.endsOn?.toString()
                ).let { if (manualFingerprint == null) it else it + ("manualRequestFingerprint" to manualFingerprint) } to created.activityId
            }
            "ROAD_TRIP_TRACK_APPEND" -> {
                val append = command.roadTripTrackAppend ?: throw IllegalArgumentException("roadTripTrackAppend payload is required")
                require(append.points.size <= 200) { "At most 200 GPS points can be synchronized in one mutation" }
                val result = roadTrips.appendTrackPoints(userId, append.tripId, append.points.map {
                    TrackPointInput(it.clientSampleId, it.sequenceNo, it.recordedAt, it.latitude, it.longitude,
                        it.accuracyMeters, it.altitudeMeters, it.speedMetersPerSecond, it.headingDegrees)
                })
                mapOf("accepted" to result.accepted, "alreadyStored" to result.alreadyStored, "lastSequenceNo" to result.lastSequenceNo) to null
            }
            "COUNTRY_MEMORY" -> {
                val count = memories.apply(userId, requireNotNull(command.countryMemory))
                mapOf("processed" to count) to null
            }
            "COUNTRY_MANUAL_MARKING" -> {
                timelineLock.lock(userId)
                val enabled = requireNotNull(command.manualMarking)
                countries.setManualMarking(userId, enabled)
                mapOf("allowManualCountryMarking" to enabled) to null
            }
            "COUNTRY_PREFERENCES_UPDATE" -> {
                val prefs = command.countryPreferences ?: throw IllegalArgumentException("countryPreferences payload is required")
                val updated = countries.updateIncludedCategories(
                    userId = userId,
                    includedCategoryCodes = prefs.includedCategoryCodes,
                    countWesternSaharaCityVisits = prefs.countWesternSaharaCityVisits,
                    acceptLanguage = null,
                    countIntegralOverseasInSovereign = prefs.countIntegralOverseasInSovereign,
                    transitThresholdMinutes = prefs.transitThresholdMinutes,
                    allowManualCountryMarking = prefs.allowManualCountryMarking
                )
                mapOf(
                    "visitedCount" to updated.visitedCount,
                    "countWesternSaharaCityVisits" to updated.countWesternSaharaCityVisits,
                    "countIntegralOverseasInSovereign" to updated.countIntegralOverseasInSovereign
                ) to null
            }
            "TRIP_HISTORICAL_UPSERT" -> {
                val t = command.tripHistoricalUpsert ?: throw IllegalArgumentException("tripHistoricalUpsert payload is required")
                val mode = runCatching { TravelMode.valueOf(t.travelMode.uppercase()) }.getOrElse { throw IllegalArgumentException("Unknown travel mode") }
                val stops = t.cityStops.map { HistoricalCityStopInput(it.geoEntityId, it.arrivalOn, it.departureOn, it.note, it.transit, it.stopId, it.visitTargetId) }
                val trip = if (t.tripId == null) roadTrips.createHistorical(userId, t.title, t.startsOn, t.endsOn, stops, t.notes, mode, "en", t.startTime, t.endTime, t.timeZoneId, creationId = command.clientMutationId, replayOfflineDraft = true)
                else roadTrips.updateHistorical(userId, t.tripId, t.title, t.startsOn, t.endsOn, stops, t.notes, mode, "en", t.startTime, t.endTime, t.timeZoneId, t.expectedRowVersion)
                mapOf("id" to trip.id) to null
            }
            "VISIT_UPDATE" -> {
                val u = command.visitUpdate ?: throw IllegalArgumentException("visitUpdate payload is required")
                val updated = visits.update(userId, u.visitId, UpdateVisitCommand(u.rowVersion, u.precision, u.startsOn, u.endsOn, u.notes))
                mapOf("id" to updated.id, "rowVersion" to updated.rowVersion) to updated.activityId
            }
            "ACTIVITY_SOFT_DELETE" -> {
                val d = command.activitySoftDelete ?: throw IllegalArgumentException("activitySoftDelete payload is required")
                // Idempotent: an already deleted (or foreign) activity changes nothing and reveals nothing (OD-08).
                val deleted = activityTrash.softDelete(userId, d.activityId)
                // Only link the idempotency row to an activity this user owns (FK on activity_id, user_id).
                val owned = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM activity WHERE id = ? AND user_id = ?)", Boolean::class.java, d.activityId, userId) ?: false
                mapOf("activityId" to d.activityId, "deleted" to deleted) to (if (owned) d.activityId else null)
            }
            "ACTIVITY_RESTORE" -> {
                val r = command.activityRestore ?: throw IllegalArgumentException("activityRestore payload is required")
                val restored = activityTrash.restore(userId, r.activityId)
                mapOf("activityId" to restored.activityId, "activityType" to restored.activityType) to restored.activityId
            }
            "COLLECTION_MEMBER_TOGGLE" -> {
                val c = command.collectionMember ?: throw IllegalArgumentException("collectionMember payload is required")
                if (c.member) collections.addMember(userId, c.collectionId, c.geoEntityId)
                else {
                    // Set semantics without throwing: a NotFoundException through the @Transactional proxy would mark this transaction rollback-only.
                    val present = jdbc.queryForObject(
                        """SELECT EXISTS(SELECT 1 FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                                          WHERE c.id = ? AND c.owner_user_id = ? AND cm.geo_entity_id = ? AND cm.removed_at IS NULL)""".trimIndent(),
                        Boolean::class.java, c.collectionId, userId, CuratedSightCatalogLoader.currentId(c.geoEntityId)
                    ) ?: false
                    if (present) collections.removeMember(userId, c.collectionId, c.geoEntityId)
                }
                mapOf("collectionId" to c.collectionId, "geoEntityId" to c.geoEntityId, "member" to c.member) to null
            }
            "WANT_MUTATE" -> {
                val w = command.wantMutation ?: throw IllegalArgumentException("wantMutation payload is required")
                val result = explore.mutate(
                    userId,
                    w.geoEntityId,
                    WantMutationDto(
                        operationId = command.clientMutationId.toString(),
                        expectedIntentRevision = w.expectedIntentRevision,
                        action = w.action,
                        episodeId = w.episodeId?.toString(),
                        evidenceId = w.evidenceId?.toString(),
                        clientOccurredAt = w.clientOccurredAt,
                    ),
                    includeUndoContext = true,
                )
                result to null
            }
            else -> throw IllegalArgumentException("Unsupported mutation type")
        }
        // Persist only the stable revision for Want. The owner-only undo hint is transient,
        // so deleting dream history does not leave a second copy of its dates in sync receipts.
        val storedResponse = if (response is WantMutationResultDto) mapOf("intentRevision" to response.intentRevision) else response
        val json = objectMapper.writeValueAsString(storedResponse)
        jdbc.update("UPDATE sync_mutation SET activity_id = ?, response_body = ?::jsonb WHERE id = ?", activityId, json, reserved.first)
        // A fresh transaction-only acknowledgement is not part of the stored idempotent response.
        if (newActualManualFlight) onNewActualManualFlight()
        return objectMapper.readTree(if (response is WantMutationResultDto) objectMapper.writeValueAsString(response) else json)
    }
}
