package io.tripventory.sync.application

import io.tripventory.aviation.api.FlightCorrectionRequest
import io.tripventory.aviation.api.ManualFlightBody
import io.tripventory.aviation.application.FlightCorrectionCommand
import io.tripventory.aviation.application.FlightCorrectionService
import io.tripventory.aviation.application.FlightSelectionService
import io.tripventory.aviation.application.ManualFlightService
import io.tripventory.common.ConflictException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.roadtrips.application.RoadTripService
import io.tripventory.roadtrips.application.TrackPointInput
import java.time.Instant
import io.tripventory.visits.application.CreateVisitCommand
import io.tripventory.visits.application.VisitEpisodeService
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitSource
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.time.LocalDate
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
    val countryPreferences: SyncCountryPreferencesPayload? = null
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
    val notes: String? = null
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
    private val roadTrips: RoadTripService,
    private val countries: CountryCatalogService,
    private val objectMapper: ObjectMapper
) {
    /**
     * Reserve-and-lock the unique client mutation key before applying the edit. A concurrent retry
     * blocks on the unique row and then receives the first committed response, not a second write.
     */
    @Transactional
    fun apply(userId: UUID, command: SyncMutationCommand): JsonNode {
        require(
            command.mutationType in setOf(
                "FLIGHT_SELECT",
                "FLIGHT_MANUAL_CREATE",
                "FLIGHT_MANUAL_CORRECTION",
                "VISIT_CREATE",
                "ROAD_TRIP_TRACK_APPEND",
                "COUNTRY_PREFERENCES_UPDATE"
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
        if (reserved.third.trim() != "{}") return objectMapper.readTree(reserved.third)

        val (response, activityId) = when (command.mutationType) {
            "FLIGHT_SELECT" -> {
                val providerCode = command.providerCode ?: throw IllegalArgumentException("providerCode is required for flight selection")
                val candidateId = command.candidateId ?: throw IllegalArgumentException("candidateId is required for flight selection")
                val saved = flightSelection.select(userId, providerCode, candidateId)
                mapOf("id" to saved.id, "status" to saved.status.name, "flightNumber" to saved.candidate.flightNumber) to saved.id
            }
            "FLIGHT_MANUAL_CREATE" -> {
                val body = command.manualFlight ?: throw IllegalArgumentException("manualFlight is required for a manual flight")
                val saved = manualFlights.create(userId, body.toCommand(command.clientMutationId)).activity
                mapOf("id" to saved.id, "status" to saved.status.name, "flightNumber" to saved.candidate.flightNumber) to saved.id
            }
            "FLIGHT_MANUAL_CORRECTION" -> {
                val flightId = command.flightId ?: throw IllegalArgumentException("flightId is required for a flight correction")
                val correction = command.flightCorrection ?: throw IllegalArgumentException("flightCorrection is required")
                val result = corrections.correct(userId, flightId, FlightCorrectionCommand(
                    correction.expectedVersion, correction.status, correction.actualDeparture, correction.actualArrival,
                    correction.actualAircraftRegistration, correction.actualDestinationIata
                ))
                result to flightId
            }
            "VISIT_CREATE" -> {
                val visit = command.visit ?: throw IllegalArgumentException("visit payload is required")
                val created = visits.create(userId, CreateVisitCommand(
                    visit.geoEntityId, visit.precision, visit.startsOn, visit.endsOn, visit.stayGroupId,
                    visit.parentEpisodeId, visit.notes, VisitSource.MANUAL_USER
                ))
                mapOf(
                    "id" to created.id,
                    "activityId" to created.activityId,
                    "geoEntityId" to created.geoEntityId,
                    "precision" to created.precision.name,
                    "startsOn" to created.startsOn?.toString(),
                    "endsOn" to created.endsOn?.toString()
                ) to created.activityId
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
            else -> throw IllegalArgumentException("Unsupported mutation type")
        }
        val json = objectMapper.writeValueAsString(response)
        jdbc.update("UPDATE sync_mutation SET activity_id = ?, response_body = ?::jsonb WHERE id = ?", activityId, json, reserved.first)
        return objectMapper.readTree(json)
    }
}
