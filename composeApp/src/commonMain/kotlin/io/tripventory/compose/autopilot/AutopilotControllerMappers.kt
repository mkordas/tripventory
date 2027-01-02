package io.tripventory.compose.autopilot

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.RoadTripSegmentDto
import io.tripventory.shared.autopilot.AutopilotActivityLabel
import io.tripventory.shared.autopilot.AutopilotMode
import io.tripventory.shared.autopilot.AutopilotSegment
import io.tripventory.shared.autopilot.FactProvenance
import kotlin.time.Instant

internal fun localOnlyTripDto(nowMs: Long): RoadTripDto {
    val nowIso = Instant.fromEpochMilliseconds(nowMs).toString()
    val localId = "local-$nowMs"
    return RoadTripDto(
        id = localId,
        activityId = "local-act-$nowMs",
        title = "Local recording",
        captureMode = "GPS_RECORDING",
        status = "RECORDING",
        startedAt = nowIso,
        rowVersion = 1L,
        createdAt = nowIso,
        trackPointCount = 0L
    )
}

internal fun parseInstantMs(iso: String?): Long? =
    iso?.let { runCatching { Instant.parse(it).toEpochMilliseconds() }.getOrNull() }

internal fun AutopilotSegment.toDto(): RoadTripSegmentDto = RoadTripSegmentDto(
    id = id,
    tripId = tripId,
    mode = mode.name,
    confidence = confidence,
    reason = reason,
    rulesVersion = rulesVersion,
    provenance = provenance.name,
    activityLabel = activityLabel?.name,
    startEpochMillis = startEpochMillis,
    endEpochMillis = endEpochMillis,
    startZoneId = startZoneId,
    endZoneId = endZoneId,
    startLocalDate = startLocalDate,
    endLocalDate = endLocalDate,
    startSequenceNo = startSequenceNo,
    endSequenceNo = endSequenceNo,
    distanceMeters = distanceMeters,
    elevationGainMeters = elevationGainMeters,
    linkedFlightId = linkedFlightId,
    isPrivate = isPrivate,
    isTransit = isTransit,
    manualOverride = manualOverride
)

internal fun RoadTripSegmentDto.toDomainSegment(): AutopilotSegment = AutopilotSegment(
    id = id,
    tripId = tripId,
    mode = runCatching { AutopilotMode.valueOf(mode) }.getOrDefault(AutopilotMode.UNKNOWN),
    confidence = confidence,
    reason = reason,
    rulesVersion = rulesVersion,
    provenance = runCatching { FactProvenance.valueOf(provenance) }.getOrDefault(FactProvenance.INFERRED),
    activityLabel = activityLabel?.let { runCatching { AutopilotActivityLabel.valueOf(it) }.getOrNull() },
    startEpochMillis = startEpochMillis,
    endEpochMillis = endEpochMillis,
    startZoneId = startZoneId,
    endZoneId = endZoneId,
    startLocalDate = startLocalDate,
    endLocalDate = endLocalDate,
    startSequenceNo = startSequenceNo,
    endSequenceNo = endSequenceNo,
    distanceMeters = distanceMeters,
    elevationGainMeters = elevationGainMeters,
    linkedFlightId = linkedFlightId,
    isPrivate = isPrivate,
    isTransit = isTransit,
    manualOverride = manualOverride
)
