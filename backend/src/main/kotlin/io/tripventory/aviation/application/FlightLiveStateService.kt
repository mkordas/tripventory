package io.tripventory.aviation.application

import io.tripventory.aviation.domain.FlightStatus
import io.tripventory.aviation.domain.FlightTimePrecision
import io.tripventory.common.ConflictException
import io.tripventory.common.NotFoundException
import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.privacy.application.LiveCollectibles
import io.tripventory.privacy.application.LiveMomentRecorder
import io.tripventory.privacy.application.SharingCircleService
import io.tripventory.privacy.domain.LiveMomentPayload
import io.tripventory.privacy.domain.LiveMomentRecordEvent
import io.tripventory.privacy.domain.LiveMomentRecordResult
import io.tripventory.shared.api.FlightLiveStateResponseDto
import io.tripventory.shared.api.LiveMomentOutcomeDto
import io.tripventory.shared.livemoments.LiveConfidence
import io.tripventory.shared.livemoments.LiveFlightState
import io.tripventory.shared.livemoments.LiveFlightWindow
import io.tripventory.shared.livemoments.LiveFlightWindowInput
import io.tripventory.shared.livemoments.LiveMomentKind
import io.tripventory.shared.livemoments.LiveMomentPolicy
import io.tripventory.shared.livemoments.LiveOrigin
import io.tripventory.shared.livemoments.consentKindOf
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/** Prefer a valid scheduled zone, then the actual airport's catalogue zone, before UTC. */
internal fun resolveLiveFlightZone(vararg candidates: String?): ZoneId = candidates.firstNotNullOfOrNull { candidate ->
    candidate?.takeIf(String::isNotBlank)?.let { runCatching { ZoneId.of(it) }.getOrNull() }
} ?: ZoneOffset.UTC

data class FlightLiveStateCommand(
    val state: LiveFlightState,
    val observedAt: Instant,
    val clientMutationId: UUID,
    val occurredAt: Instant? = null,
)

/**
 * Live flight state transitions (`POST /api/v1/flights/{id}/live-state`, TV-1060).
 *
 * - Validates ownership (404 for unknown/foreign/deleted flights), status (`PLANNED` or `COMPLETED` only, else 409)
 *   and window via shared [LiveFlightWindow] (409 outside window).
 * - `DEPARTED` performs no fact write and emits `UPCOMING_COUNTRY` only when the arrival country is in the user's
 *   counting universe and not yet counted.
 * - `LANDED` completes a `PLANNED` timed segment once through [FlightCorrectionService] (provenance `USER_LIVE_LANDED`)
 *   and emits `LANDED` with server-assigned origin [LiveOrigin.LIVE_FLIGHT_STATE].
 */
@Service
class FlightLiveStateService(
    private val jdbc: JdbcTemplate,
    private val flightRepository: FlightActivityRepository,
    private val corrections: FlightCorrectionService,
    private val countries: CountryCatalogService,
    private val liveMoments: LiveMomentRecorder,
    private val sharingCircles: SharingCircleService,
    private val collectibles: LiveCollectibles,
    private val clock: Clock = Clock.systemUTC(),
) {
    @Transactional
    fun record(userId: UUID, flightId: UUID, command: FlightLiveStateCommand): FlightLiveStateResponseDto {
        flightRepository.lockUserTimeline(userId)
        val segment = loadOwnedFlight(userId, flightId)
        if (!LiveFlightWindow.isStatusEligible(segment.status.name)) {
            throw ConflictException("Live state updates apply only to planned or completed flights.")
        }
        val windowTime = command.occurredAt ?: command.observedAt
        val windowInput = LiveFlightWindowInput(
            status = segment.status.name,
            timePrecision = segment.timePrecision.name,
            scheduledDeparture = segment.scheduledDepartureAt?.toKotlinInstant(),
            scheduledArrival = segment.scheduledArrivalAt?.toKotlinInstant(),
            scheduledDepartureDate = segment.scheduledDepartureDate?.toKotlinLocalDate(),
            departureTimeZoneId = segment.departureZoneId,
        )
        if (!LiveFlightWindow.isAllowed(windowInput, command.state, windowTime.toKotlinInstant())) {
            throw ConflictException("This flight is outside its live window.")
        }

        val processedAt = clock.instant()
        return when (command.state) {
            LiveFlightState.DEPARTED -> handleDeparted(userId, segment, command, processedAt)
            LiveFlightState.LANDED -> handleLanded(userId, segment, command, processedAt)
        }
    }

    private fun handleDeparted(
        userId: UUID,
        segment: OwnedFlightRow,
        command: FlightLiveStateCommand,
        processedAt: Instant,
    ): FlightLiveStateResponseDto {
        val unvisitedCountryId = countries.unvisitedCountingCountryForAirport(userId, segment.destinationAirportId)
        val outcome = unvisitedCountryId?.let { countryId ->
            val zone = resolveLiveFlightZone(segment.departureZoneId)
            val localDate = command.observedAt.atZone(zone).toLocalDate()
            val result = liveMoments.record(
                LiveMomentRecordEvent(
                    userId = userId,
                    kind = LiveMomentKind.UPCOMING_COUNTRY,
                    origin = LiveOrigin.LIVE_FLIGHT_STATE,
                    placeEntityId = countryId,
                    sourceRef = segment.activityId.toString(),
                    occurredAt = command.observedAt,
                    observedAt = command.observedAt,
                    processedAt = processedAt,
                    confidence = LiveConfidence.USER_CONFIRMED,
                    localDate = localDate,
                    zoneId = zone,
                    payload = LiveMomentPayload(countryEntityId = countryId),
                ),
            )
            toOutcome(userId, LiveMomentKind.UPCOMING_COUNTRY, command.observedAt, result)
        }
        return FlightLiveStateResponseDto(
            flightId = segment.activityId.toString(),
            state = LiveFlightState.DEPARTED.name,
            flightStatus = segment.status.name,
            rowVersion = segment.rowVersion,
            completedFlight = false,
            actualArrivalUtc = segment.actualArrivalAt?.toString(),
            actualArrivalSource = segment.actualArrivalSource,
            moment = outcome,
        )
    }

    private fun handleLanded(
        userId: UUID,
        segment: OwnedFlightRow,
        command: FlightLiveStateCommand,
        processedAt: Instant,
    ): FlightLiveStateResponseDto {
        val effectiveOccurredAt = command.occurredAt ?: command.observedAt
        val clockHonest = !command.observedAt.isAfter(processedAt.plus(MAX_CLOCK_SKEW)) &&
            !effectiveOccurredAt.isAfter(command.observedAt)
        val canComplete =
            clockHonest &&
            segment.status == FlightStatus.PLANNED &&
            segment.timePrecision == FlightTimePrecision.EXACT_INSTANT
        val before = if (canComplete) collectibles.beforeWrite(userId) else null
        val landingResult = if (canComplete) {
            corrections.completeFromLiveLanding(
                userId = userId,
                flightId = segment.activityId,
                observedAt = command.observedAt,
                writeActualArrival = command.occurredAt == null,
            )
        } else {
            LiveLandingResult(
                status = segment.status,
                rowVersion = segment.rowVersion,
                completed = false,
                actualArrivalAt = segment.actualArrivalAt,
                actualArrivalSource = segment.actualArrivalSource,
            )
        }

        val arrivalZone = resolveLiveFlightZone(segment.arrivalZoneId)
        val localDate = effectiveOccurredAt.atZone(arrivalZone).toLocalDate()
        val event = LiveMomentRecordEvent(
            userId = userId,
            kind = LiveMomentKind.LANDED,
            origin = LiveOrigin.LIVE_FLIGHT_STATE,
            placeEntityId = segment.destinationAirportId,
            sourceRef = segment.activityId.toString(),
            occurredAt = effectiveOccurredAt,
            observedAt = command.observedAt,
            processedAt = processedAt,
            confidence = LiveConfidence.USER_CONFIRMED,
            localDate = localDate,
            zoneId = arrivalZone,
            payload = LiveMomentPayload(
                departureAirportEntityId = segment.originAirportId,
                arrivalAirportEntityId = segment.destinationAirportId,
            ),
        )
        val result = liveMoments.record(event)
        if (landingResult.completed) collectibles.afterWrite(before, event)

        return FlightLiveStateResponseDto(
            flightId = segment.activityId.toString(),
            state = LiveFlightState.LANDED.name,
            flightStatus = landingResult.status.name,
            rowVersion = landingResult.rowVersion,
            completedFlight = landingResult.completed,
            actualArrivalUtc = landingResult.actualArrivalAt?.toString(),
            actualArrivalSource = landingResult.actualArrivalSource,
            moment = toOutcome(userId, LiveMomentKind.LANDED, effectiveOccurredAt, result),
        )
    }

    private fun toOutcome(
        userId: UUID,
        kind: LiveMomentKind,
        occurredAt: Instant,
        result: LiveMomentRecordResult,
    ): LiveMomentOutcomeDto = when (result) {
        is LiveMomentRecordResult.Recorded -> LiveMomentOutcomeDto(
            momentId = result.momentId.toString(),
            kind = kind.name,
            status = "RECORDED",
            visibleAt = result.visibleAt.toString(),
            sharedWithCircles = sharingCircles.consentedCircleNames(userId, consentKindOf(kind), occurredAt),
        )
        is LiveMomentRecordResult.Suppressed -> LiveMomentOutcomeDto(
            kind = kind.name,
            status = "SUPPRESSED",
            suppressionReason = result.reason.name,
        )
    }

    private data class OwnedFlightRow(
        val activityId: UUID,
        val status: FlightStatus,
        val timePrecision: FlightTimePrecision,
        val rowVersion: Long,
        val originAirportId: UUID,
        val destinationAirportId: UUID,
        val scheduledDepartureAt: Instant?,
        val scheduledArrivalAt: Instant?,
        val scheduledDepartureDate: LocalDate?,
        val departureZoneId: String?,
        val arrivalZoneId: String?,
        val actualArrivalAt: Instant?,
        val actualArrivalSource: String?,
    )

    private fun loadOwnedFlight(userId: UUID, flightId: UUID): OwnedFlightRow = jdbc.query(
        """SELECT f.activity_id, f.flight_status, f.time_precision, a.row_version,
                  f.origin_airport_id, f.destination_airport_id,
                  f.scheduled_departure_at, f.scheduled_arrival_at, f.scheduled_departure_date,
                  f.scheduled_departure_zone AS departure_zone, origin.timezone_id AS departure_airport_zone,
                  f.scheduled_arrival_zone AS arrival_zone, destination.timezone_id AS arrival_airport_zone,
                  f.actual_arrival_at, f.actual_arrival_source
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id
             JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
             JOIN airport_detail destination ON destination.geo_entity_id = f.destination_airport_id
            WHERE f.activity_id = ? AND f.user_id = ? AND a.deleted_at IS NULL
            FOR UPDATE OF a, f""".trimIndent(),
        { rs, _ ->
            OwnedFlightRow(
                activityId = rs.getObject("activity_id", UUID::class.java),
                status = FlightStatus.valueOf(rs.getString("flight_status")),
                timePrecision = FlightTimePrecision.valueOf(rs.getString("time_precision")),
                rowVersion = rs.getLong("row_version"),
                originAirportId = rs.getObject("origin_airport_id", UUID::class.java),
                destinationAirportId = rs.getObject("destination_airport_id", UUID::class.java),
                scheduledDepartureAt = rs.getTimestamp("scheduled_departure_at")?.toInstant(),
                scheduledArrivalAt = rs.getTimestamp("scheduled_arrival_at")?.toInstant(),
                scheduledDepartureDate = rs.getObject("scheduled_departure_date", LocalDate::class.java),
                departureZoneId = resolveLiveFlightZone(rs.getString("departure_zone"), rs.getString("departure_airport_zone")).id,
                arrivalZoneId = resolveLiveFlightZone(rs.getString("arrival_zone"), rs.getString("arrival_airport_zone")).id,
                actualArrivalAt = rs.getTimestamp("actual_arrival_at")?.toInstant(),
                actualArrivalSource = rs.getString("actual_arrival_source"),
            )
        },
        flightId,
        userId,
    ).firstOrNull() ?: throw NotFoundException("Flight was not found.")

    private fun Instant.toKotlinInstant(): kotlin.time.Instant =
        kotlin.time.Instant.fromEpochSeconds(epochSecond, nano)

    private companion object {
        val MAX_CLOCK_SKEW: Duration = Duration.ofMillis(LiveMomentPolicy.MAX_CLOCK_SKEW.inWholeMilliseconds)
    }
}
