package io.tripventory.flightshare.application

import io.tripventory.aviation.application.LiveFlightKey
import io.tripventory.aviation.infrastructure.jdbc.JdbcLiveFlightTrackRepository
import io.tripventory.aviation.infrastructure.jdbc.StoredLiveFlightTrack
import io.tripventory.flightshare.infrastructure.jdbc.JdbcFlightShareSessionRepository
import io.tripventory.flightshare.infrastructure.jdbc.SessionLegRow
import io.tripventory.shared.api.SharedFlightStatusKind
import io.tripventory.shared.api.SharedFlightStatusSnapshotDto
import io.tripventory.shared.api.StatusEvidenceSource
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

/**
 * Projects honest shared flight statuses by reading the canonical `flight_live_track` cache
 * (zero per-observer provider fanout) plus explicit manual personal arrival confirmations.
 * Evaluates all legs in scope against the clock and per-leg live events.
 * Never infers boarding, personal safety, confirmed landing, or aircraft coordinates from the clock.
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
        val sortedLegs = legs.sortedWith(compareBy({ it.legOrder }, { it.scheduledDepAt ?: Instant.EPOCH }))
        val now = clock.instant()
        val last = sortedLegs.last()
        val finalDestZone = zoneOrUtc(last.arrivalZone)
        val finalDestLocalTime = localClock(now, finalDestZone)

        // Only treat the journey as PERSONALLY_CONFIRMED when the FINAL leg in scope is confirmed.
        val personalAt = last.hostFlightId?.let { sessions.findPersonalArrival(it, hostUserId) }
        if (personalAt != null) {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.PERSONALLY_CONFIRMED,
                evidenceSource = StatusEvidenceSource.USER_CONFIRMED,
                primaryTimeLocal = last.scheduledArrLocal,
                arrivalDisplayLocal = personalAt.atZone(finalDestZone).toLocalDateTime().toString().take(16),
                destinationLocalTime = finalDestLocalTime,
                personalConfirmedAtUtc = personalAt.toString(),
                personalConfirmedByName = hostDisplayName,
                lastUpdatedAtUtc = personalAt.toString(),
                freshnessMinutes = Duration.between(personalAt, now).toMinutes().coerceAtLeast(0).toInt(),
                activeLegId = legRef(last),
            )
        }

        // Load canonical live track per leg (zero provider API calls per observer).
        val tracks = sortedLegs.associate { leg -> leg.id to loadTrack(leg) }

        // Select the active leg based on provider events and clock.
        var activeIndex = sortedLegs.lastIndex
        var inProgressConnectionAfterIndex: Int? = null

        for (i in sortedLegs.indices) {
            val leg = sortedLegs[i]
            val track = tracks[leg.id]
            val opStatus = track?.operationalStatus?.uppercase().orEmpty()
            val cancelled = opStatus == "CANCELLED" || track?.phase == "CANCELLED" || leg.flightStatus == "CANCELLED"
            val diverted = opStatus == "DIVERTED" || track?.phase == "DIVERTED" || track?.actualDestinationIata != null
            if (cancelled || diverted) {
                activeIndex = i
                break
            }
            val providerLanded = track != null && (track.runwayArrivalAt != null || track.phase == "LANDED")
            val effectiveArr = track?.revisedArrivalAt ?: leg.scheduledArrAt
            val scheduledArrPassed = effectiveArr != null && !effectiveArr.isAfter(now)
            val stillFlying = track != null && track.phase in setOf("AIRBORNE", "IN_FLIGHT") &&
                Duration.between(track.lastPolledAt, now).toMinutes() <= STALE_MINUTES
            val legFinished = providerLanded || (scheduledArrPassed && !stillFlying)

            if (!legFinished) {
                activeIndex = i
                break
            }
            // Leg i has arrived (or scheduled arrival passed). NEVER end journey while onward legs remain!
            if (i < sortedLegs.lastIndex) {
                val next = sortedLegs[i + 1]
                val nextTrack = tracks[next.id]
                val nextActiveOrDone = nextTrack?.phase in setOf("IN_FLIGHT", "AIRBORNE", "LANDED", "CANCELLED", "DIVERTED") ||
                    nextTrack?.actualDestinationIata != null ||
                    nextTrack?.runwayArrivalAt != null ||
                    next.flightStatus == "CANCELLED"
                val nextDep = nextTrack?.revisedDepartureAt ?: next.scheduledDepAt
                val nextDepartedByClock = nextDep != null && !nextDep.isAfter(now)
                if (leg.destinationIata == next.originIata && !nextActiveOrDone && !nextDepartedByClock) {
                    activeIndex = i + 1
                    inProgressConnectionAfterIndex = i
                    break
                }
            } else {
                activeIndex = i
            }
        }

        // Ongoing connection between leg[prevIdx] and leg[prevIdx + 1].
        if (inProgressConnectionAfterIndex != null) {
            val prev = sortedLegs[inProgressConnectionAfterIndex]
            val next = sortedLegs[inProgressConnectionAfterIndex + 1]
            val prevTrack = tracks[prev.id]
            val nextTrack = tracks[next.id]
            val prevArr = prevTrack?.runwayArrivalAt ?: prevTrack?.revisedArrivalAt ?: prev.scheduledArrAt
            val nextDep = nextTrack?.revisedDepartureAt ?: next.scheduledDepAt
            val wait = if (prevArr != null && nextDep != null) {
                Duration.between(prevArr, nextDep).toMinutes().toInt()
            } else null
            val nextDepLocal = nextTrack?.revisedDepartureAt?.atZone(zoneOrUtc(next.departureZone))
                ?.toLocalDateTime()?.toString()?.take(16) ?: next.scheduledDepLocal
            val freshnessTrack = listOfNotNull(nextTrack, prevTrack).maxByOrNull { it.lastPolledAt }
            val freshness = freshnessTrack?.let { Duration.between(it.lastPolledAt, now).toMinutes().coerceAtLeast(0).toInt() }
            val evidence = if (prevTrack?.runwayArrivalAt != null || prevTrack?.phase == "LANDED") {
                StatusEvidenceSource.PROVIDER_CONFIRMED
            } else if (nextTrack?.revisedDepartureAt != null || prevTrack?.revisedArrivalAt != null) {
                StatusEvidenceSource.ESTIMATED
            } else {
                StatusEvidenceSource.SCHEDULED
            }
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.CONNECTION,
                evidenceSource = evidence,
                primaryTimeLocal = nextDepLocal,
                destinationLocalTime = finalDestLocalTime,
                connectionAirportIata = prev.destinationIata,
                connectionNextDepartureLocal = nextDepLocal,
                connectionWaitMinutes = wait,
                connectionRemainingMinutes = nextDep?.let { Duration.between(now, it).toMinutes().coerceAtLeast(0).toInt() },
                aircraftLandedAtUtc = (prevTrack?.runwayArrivalAt ?: prevTrack?.observedAt?.takeIf { prevTrack.phase == "LANDED" })?.toString(),
                lastUpdatedAtUtc = freshnessTrack?.lastPolledAt?.toString(),
                freshnessMinutes = freshness,
                activeLegId = legRef(next),
                connectionInProgress = true,
            )
        }

        val activeLeg = sortedLegs[activeIndex]
        val activeTrack = tracks[activeLeg.id]
        val activeDestZone = zoneOrUtc(activeLeg.arrivalZone ?: last.arrivalZone)
        val destLocalTime = localClock(now, activeDestZone)

        if (activeTrack != null) {
            val freshness = Duration.between(activeTrack.lastPolledAt, now).toMinutes().coerceAtLeast(0).toInt()
            val stale = freshness > STALE_MINUTES && activeTrack.phase !in setOf("LANDED", "CANCELLED", "DIVERTED")
            val opStatus = activeTrack.operationalStatus?.uppercase().orEmpty()
            return when {
                opStatus == "CANCELLED" || activeTrack.phase == "CANCELLED" || activeLeg.flightStatus == "CANCELLED" ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.CANCELLED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        originalTimeLocal = activeLeg.scheduledDepLocal,
                        destinationLocalTime = destLocalTime,
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        activeLegId = legRef(activeLeg),
                    )
                opStatus == "DIVERTED" || activeTrack.phase == "DIVERTED" || activeTrack.actualDestinationIata != null ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.DIVERTED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        actualDestinationIata = activeTrack.actualDestinationIata,
                        destinationLocalTime = destLocalTime,
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        activeLegId = legRef(activeLeg),
                    )
                activeTrack.runwayArrivalAt != null || activeTrack.phase == "LANDED" ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.LANDED,
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        primaryTimeLocal = activeLeg.scheduledArrLocal,
                        destinationLocalTime = destLocalTime,
                        aircraftLandedAtUtc = activeTrack.runwayArrivalAt?.toString(),
                        arrivalDisplayLocal = activeTrack.runwayArrivalAt?.atZone(activeDestZone)?.toLocalDateTime()?.toString()?.take(16),
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        activeLegId = legRef(activeLeg),
                    )
                stale ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.STALE_OR_UNKNOWN,
                        evidenceSource = StatusEvidenceSource.SCHEDULED,
                        primaryTimeLocal = activeLeg.scheduledDepLocal,
                        destinationLocalTime = destLocalTime,
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        activeLegId = legRef(activeLeg),
                    )
                activeTrack.phase == "IN_FLIGHT" || activeTrack.phase == "AIRBORNE" -> {
                    val eta = activeTrack.revisedArrivalAt ?: activeLeg.scheduledArrAt
                    val remaining = eta?.let { Duration.between(now, it).toMinutes().coerceAtLeast(0).toInt() }
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.IN_FLIGHT,
                        arrivalDisplayLocal = activeTrack.revisedArrivalAt?.atZone(activeDestZone)?.toLocalDateTime()?.toString()?.take(16),
                        evidenceSource = StatusEvidenceSource.PROVIDER_CONFIRMED,
                        primaryTimeLocal = eta?.atZone(activeDestZone)?.toLocalDateTime()?.toString()?.take(16) ?: activeLeg.scheduledArrLocal,
                        destinationLocalTime = destLocalTime,
                        remainingMinutes = remaining,
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        illustrativeProgress = activeTrack.latitude == null || activeTrack.longitude == null,
                        activeLegId = legRef(activeLeg),
                    )
                }
                activeTrack.revisedDepartureAt != null && activeLeg.scheduledDepAt != null &&
                    Duration.between(activeLeg.scheduledDepAt, activeTrack.revisedDepartureAt).toMinutes() >= 15L ->
                    SharedFlightStatusSnapshotDto(
                        kind = SharedFlightStatusKind.DELAYED,
                        arrivalDisplayLocal = activeTrack.revisedArrivalAt?.atZone(activeDestZone)?.toLocalDateTime()?.toString()?.take(16),
                        evidenceSource = StatusEvidenceSource.ESTIMATED,
                        primaryTimeLocal = activeTrack.revisedDepartureAt.atZone(zoneOrUtc(activeLeg.departureZone)).toLocalDateTime().toString().take(16),
                        originalTimeLocal = activeLeg.scheduledDepLocal,
                        destinationLocalTime = destLocalTime,
                        lastUpdatedAtUtc = activeTrack.lastPolledAt.toString(),
                        freshnessMinutes = freshness,
                        activeLegId = legRef(activeLeg),
                    )
                else -> scheduledOrPlannedConnection(sortedLegs, activeIndex, destLocalTime, activeTrack.lastPolledAt.toString(), freshness)
            }
        }

        if (activeLeg.flightStatus == "CANCELLED") {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.CANCELLED,
                evidenceSource = StatusEvidenceSource.USER_CONFIRMED,
                originalTimeLocal = activeLeg.scheduledDepLocal,
                destinationLocalTime = destLocalTime,
                activeLegId = legRef(activeLeg),
            )
        }
        // Without a provider, never fabricate a landing when scheduled arrival has passed.
        if (activeIndex == sortedLegs.lastIndex && activeLeg.scheduledArrAt != null && !activeLeg.scheduledArrAt.isAfter(now)) {
            return SharedFlightStatusSnapshotDto(
                kind = SharedFlightStatusKind.STALE_OR_UNKNOWN,
                evidenceSource = StatusEvidenceSource.SCHEDULED,
                primaryTimeLocal = activeLeg.scheduledArrLocal,
                destinationLocalTime = destLocalTime,
                activeLegId = legRef(activeLeg),
            )
        }
        return scheduledOrPlannedConnection(sortedLegs, activeIndex, destLocalTime, null, null)
    }

    private fun scheduledOrPlannedConnection(
        sortedLegs: List<SessionLegRow>,
        activeIndex: Int,
        destinationLocalTime: String,
        lastUpdated: String?,
        freshness: Int?,
    ): SharedFlightStatusSnapshotDto {
        val active = sortedLegs[activeIndex]
        if (activeIndex < sortedLegs.lastIndex) {
            val next = sortedLegs[activeIndex + 1]
            val wait = if (active.scheduledArrAt != null && next.scheduledDepAt != null) {
                Duration.between(active.scheduledArrAt, next.scheduledDepAt).toMinutes().toInt().takeIf { it >= 0 }
            } else null
            if (wait != null && active.destinationIata == next.originIata) {
                return SharedFlightStatusSnapshotDto(
                    kind = SharedFlightStatusKind.CONNECTION,
                    evidenceSource = StatusEvidenceSource.SCHEDULED,
                    primaryTimeLocal = active.scheduledDepLocal,
                    destinationLocalTime = destinationLocalTime,
                    connectionAirportIata = active.destinationIata,
                    connectionNextDepartureLocal = next.scheduledDepLocal,
                    connectionWaitMinutes = wait,
                    lastUpdatedAtUtc = lastUpdated,
                    freshnessMinutes = freshness,
                    activeLegId = legRef(active),
                    connectionInProgress = false,
                )
            }
        }
        return SharedFlightStatusSnapshotDto(
            kind = SharedFlightStatusKind.SCHEDULED,
            evidenceSource = StatusEvidenceSource.SCHEDULED,
            primaryTimeLocal = active.scheduledDepLocal,
            destinationLocalTime = destinationLocalTime,
            lastUpdatedAtUtc = lastUpdated,
            freshnessMinutes = freshness,
            activeLegId = legRef(active),
        )
    }

    private fun legRef(leg: SessionLegRow): String = leg.hostFlightId?.toString() ?: leg.id.toString()

    private fun loadTrack(leg: SessionLegRow): StoredLiveFlightTrack? {
        if (leg.scheduledDepAt == null || leg.flightNumber.isBlank()) return null
        val key = LiveFlightKey(
            flightNumber = leg.flightNumber.replace(" ", "").uppercase(),
            departureDateUtc = leg.scheduledDepAt.atZone(ZoneOffset.UTC).toLocalDate(),
            originIata = leg.originIata,
            destinationIata = leg.destinationIata,
            scheduledDepartureAt = leg.scheduledDepAt,
        )
        return runCatching { liveTracks.findByKey(key, includePoints = false) }.getOrNull()
    }

    private fun zoneOrUtc(id: String?): ZoneId =
        runCatching { id?.let(ZoneId::of) }.getOrNull() ?: ZoneOffset.UTC

    private fun localClock(now: Instant, zone: ZoneId): String =
        now.atZone(zone).toLocalTime().toString().take(5)

    private companion object {
        const val STALE_MINUTES = 45
    }
}
