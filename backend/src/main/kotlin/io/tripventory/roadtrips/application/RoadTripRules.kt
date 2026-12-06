package io.tripventory.roadtrips.application

import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/** Rules for preserving an observed or user-entered trip. This module never calculates a route. */
object RoadTripRules {
    fun validateLegDistance(distanceKm: Double?) {
        require(distanceKm == null || distanceKm.isFinite() && distanceKm in 0.0..100000.0) {
            "A city-to-city distance must be between 0 and 100,000 km"
        }
    }

    fun validateHistorical(
        title: String?,
        startsOn: LocalDate?,
        endsOn: LocalDate?,
        cityIds: List<UUID>,
        notes: String?
    ) {
        require(title == null || title.trim().length <= 160) { "Trip title must contain at most 160 characters" }
        require((startsOn == null) == (endsOn == null)) { "Give both the trip start and end date, or neither" }
        require(startsOn == null || endsOn == null || !startsOn.isAfter(endsOn)) { "Trip start date must not be after end date" }
        require(cityIds.isNotEmpty() && cityIds.size <= 200) { "Add between 1 and 200 cities in the order you visited them" }
        require(notes == null || notes.length <= 2000) { "Trip notes are too long" }
    }

    fun validateTrackBatch(points: List<TrackPointInput>) {
        require(points.isNotEmpty() && points.size <= 200) { "Send between 1 and 200 GPS points per batch" }
        require(points.map { it.clientSampleId }.distinct().size == points.size) { "GPS batch contains duplicate sample IDs" }
        require(points.map { it.sequenceNo }.distinct().size == points.size) { "GPS batch contains duplicate sequence numbers" }
        require(points == points.sortedBy { it.sequenceNo }) { "GPS points must be ordered by sequence number" }
        points.forEach { point ->
            require(point.sequenceNo >= 0) { "GPS sequence number must be non-negative" }
            require(point.latitude.isFinite() && point.latitude in -90.0..90.0) { "GPS latitude is out of range" }
            require(point.longitude.isFinite() && point.longitude in -180.0..180.0) { "GPS longitude is out of range" }
            require(point.accuracyMeters.isFinite() && point.accuracyMeters in 0.0..10_000.0) { "GPS accuracy is out of range" }
            require(point.altitudeMeters == null || point.altitudeMeters.isFinite()) { "GPS altitude must be finite" }
            require(point.speedMetersPerSecond == null || point.speedMetersPerSecond.isFinite() && point.speedMetersPerSecond >= 0.0) { "GPS speed must be non-negative" }
            require(point.headingDegrees == null || point.headingDegrees.isFinite() && point.headingDegrees in 0.0..360.0) { "GPS heading must be between 0 and 360 degrees" }
        }
        require(points.zipWithNext().all { (a, b) -> !b.recordedAt.isBefore(a.recordedAt) }) {
            "GPS sample timestamps must not move backwards"
        }
    }

    fun requireMonotonicAppend(
        previousSequence: Long?,
        previousRecordedAt: Instant?,
        incoming: TrackPointInput
    ) {
        require(previousSequence == null || incoming.sequenceNo > previousSequence) {
            "GPS sequence number must be greater than the last saved sample"
        }
        require(previousRecordedAt == null || !incoming.recordedAt.isBefore(previousRecordedAt)) {
            "GPS sample time must not be earlier than the last saved sample"
        }
    }
}

data class TrackPointInput(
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
