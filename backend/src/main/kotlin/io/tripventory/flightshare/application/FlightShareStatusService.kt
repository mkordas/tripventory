package io.tripventory.flightshare.application

import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.infrastructure.jdbc.JdbcLiveFlightTrackRepository
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.api.SharedFlightStatusSnapshotDto
import io.tripventory.shared.api.StatusEvidenceSource
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Projects honest shared flight statuses by reading the canonical `flight_live_track` cache
 * (zero per-observer provider fanout) plus explicit manual personal arrival confirmations.
 * Never infers boarding, personal safety, or live aircraft coordinates from the clock.
 */
@Service
class FlightShareStatusService(
    private val sessions: JdbcFlightShareSessionRepository,
    private val liveTracks: JdbcLiveFlightTrackRepository,
    private val clock: Clock = Clock.systemUTC(),
) {
    fun statusForLegs(
        legs: List<SessionLegRow>,
        hostUserId: UUID,
        hostDisplayName: String,
        revokedOrExpired: Boolean = false,
    ): SharedFlightStatusSnapshotDto {
        if (revokedOrExpired || legs.isEmpty()) {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.REVOKED_OR_EXPIRED,
                evidenceSource = StatusEvidenceSource.SCHEDULED,
            )
        }
        val now = clock.instant()
        val primary = legs.first()
        val last = legs.last()
        val destZone = runCatching { last.arrivalZone?.let(ZoneId::of) }.getOrNull() ?: ZoneOffset.UTC
        val destinationLocalTime = now.atZone(destZone).toLocalTime().toString().take(5)

        // Personal arrival confirmation is explicit and distinct from aircraft landing.
        val personalAt = last.hostFlightId?.let { sessions.findPersonalArrival(it, hostUserId) }
        if (personalAt != null) {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.PERSONALLY_CONFIRMED,
                evidenceSource = StatusEvidenceSource.USER_CONFIRMED,
                primaryTimeLocal = primary.scheduledArrLocal,
                destinationLocalTime = destinationLocalTime,
                personalConfirmedAtUtc = personalAt.toString(),
                personalConfirmedByName = hostDisplayName,
                lastUpdatedAtUtc = personalAt.toString(),
                freshnessMinutes = Duration.between(personalAt, now).toMinutes().coerceAtLeast(0).toInt(),
            )
        }

        // Read shared canonical live cache (zero provider API call per observer).
        val track = if (primary.scheduledDepAt != null && primary.flightNumber.isNotBlank()) {
            val key = LiveFlightKey(
                flightNumber = primary.flightNumber.replace(" ", "").uppercase(),
                departureDateUtc = primary.scheduledDepAt.atZone(ZoneOffset.UTC).toLocalDate(),
                originIata = primary.originIata,
                destinationIata = primary.destinationIata,
                scheduledDepartureAt = primary.scheduledDepAt,
            )
            runCatching { liveTracks.findByKey(key, includePoints = false) }.getOrNull()
        } else null

        if (track != null) {
            val freshness = Duration.between(track.lastPolledAt, now).toMinutes().coerceAtLeast(0).toInt()
            val stale = freshness > STALE_MINUTES && track.phase !in setOf("LANDED", "CANCELLED", "DIVERTED")
            val opStatus = track.operationalStatus?.uppercase().orEmpty()
            return when {
                opStatus == "CANCELLED" || track.phase == "CANCELLED" || primary.flightStatus == "CANCELLED" ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.CANCELLED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        originalTimeLocal = primary.scheduledDepLocal,
                        destinationLocalTime = destinationLocalTime,
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                    )
                opStatus == "DIVERTED" || track.phase == "DIVERTED" || track.actualDestinationIata != null ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.DIVERTED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        actualDestinationIata = track.actualDestinationIata,
                        destinationLocalTime = destinationLocalTime,
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                    )
                track.runwayArrivalAt != null || track.phase == "LANDED" ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.LANDED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        primaryTimeLocal = primary.scheduledArrLocal,
                        destinationLocalTime = destinationLocalTime,
                        aircraftLandedAtUtc = (track.runwayArrivalAt ?: track.observedAt)?.toString(),
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                    )
                stale ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.STALE_OR_UNKNOWN,
                        evidenceSource = StatusEvidenceSource.SCHEDULED,
                        primaryTimeLocal = primary.scheduledDepLocal,
                        destinationLocalTime = destinationLocalTime,
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                    )
                track.revisedDepartureAt != null && primary.scheduledDepAt != null &&
                    Duration.between(primary.scheduledDepAt, track.revisedDepartureAt).toMinutes() >= 15L ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.DELAYED,
                        evidenceSource = StatusEvidenceSource.ESTIMATED,
                        primaryTimeLocal = track.revisedDepartureAt.atZone(runCatching { primary.departureZone?.let(ZoneId::of) }.getOrNull() ?: ZoneOffset.UTC).toLocalDateTime().toString().take(16),
                        originalTimeLocal = primary.scheduledDepLocal,
                        destinationLocalTime = destinationLocalTime,
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                    )
                track.phase == "IN_FLIGHT" || track.phase == "AIRBORNE" -> {
                    val eta = track.revisedArrivalAt ?: primary.scheduledArrAt
                    val remaining = eta?.let { Duration.between(now, it).toMinutes().coerceAtLeast(0).toInt() }
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.IN_FLIGHT,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        primaryTimeLocal = eta?.atZone(destZone)?.toLocalDateTime()?.toString()?.take(16) ?: primary.scheduledArrLocal,
                        destinationLocalTime = destinationLocalTime,
                        remainingMinutes = remaining,
                        lastUpdatedAtUtc = track.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        illustrativeProgress = track.latitude == null || track.longitude == null,
                    )
                }
                else -> scheduledOrConnection(legs, destinationLocalTime, track.lastPolledAt.toString(), freshness)
            }
        }

        if (primary.flightStatus == "CANCELLED") {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.CANCELLED,
                evidenceSource = StatusEvidenceSource.USER_CONFIRMED,
                originalTimeLocal = primary.scheduledDepLocal,
                destinationLocalTime = destinationLocalTime,
            )
        }
        return scheduledOrConnection(legs, destinationLocalTime, null, null)
    }

    private fun scheduledOrConnection(
        legs: List<SessionLegRow>,
        destinationLocalTime: String,
        lastUpdated: String?,
        freshness: Int?,
    ): SharedFlightStatusSnapshotDto {
        val primary = legs.first()
        if (legs.size >= 2) {
            val second = legs[1]
            val wait = if (primary.scheduledArrAt != null && second.scheduledDepAt != null) {
                Duration.between(primary.scheduledArrAt, second.scheduledDepAt).toMinutes().toInt().takeIf { it >= 0 }
            } else null
            if (wait != null && primary.destinationIata == second.originIata) {
                return SharedFlightStatusSnapshotDto(
                    kind = SharedFlightStatusKind.CONNECTION,
                    evidenceSource = StatusEvidenceSource.SCHEDULED,
                    primaryTimeLocal = primary.scheduledDepLocal,
                    destinationLocalTime = destinationLocalTime,
                    connectionAirportIata = primary.destinationIata,
                    connectionNextDepartureLocal = second.scheduledDepLocal,
                    connectionWaitMinutes = wait,
                    lastUpdatedAtUtc = lastUpdated,
                    freshnessMinutes = freshness,
                )
            }
        }
        return SharedFlightStatusSnapshotDto(
            kind = SharedFlightStatusKind.SCHEDULED,
            evidenceSource = StatusEvidenceSource.SCHEDULED,
            primaryTimeLocal = primary.scheduledDepLocal,
            destinationLocalTime = destinationLocalTime,
            lastUpdatedAtUtc = lastUpdated,
            freshnessMinutes = freshness,
        )
    }

    private companion object {
        const val STALE_MINUTES = 45
    }
}
