package io.tripventory.roadtrips.application

import io.tripventory.shared.domain.ActivityInterval
import io.tripventory.shared.domain.ActivityRelation
import io.tripventory.shared.domain.TravelMode
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/** Persistence port of the road-trip feature; the JDBC adapter lives in `infrastructure/jdbc` (TV-205). Callers own locking and transactions. */
interface RoadTripRepository {
    /** `geo_entity` id -> (entity type, canonical name) for each requested id that exists. */
    fun findEntityTypesAndNames(ids: List<UUID>): Map<UUID, Pair<String, String>>

    /** Dated, non-cancelled, non-deleted activities of the user except [excludeActivityId]. */
    fun findOccupiedIntervals(userId: UUID, excludeActivityId: UUID): List<ActivityInterval>
    fun findActivityRelations(userId: UUID): List<ActivityRelation>

    fun insertHistoricalActivity(activityId: UUID, userId: UUID, travelMode: TravelMode, startAtMillis: Long?, endAtMillis: Long?)
    fun insertHistoricalTrip(
        id: UUID, userId: UUID, activityId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode,
        startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?, notes: String?
    )
    fun insertCityStops(tripId: UUID, userId: UUID, cityStops: List<HistoricalCityStopInput>)
    fun deleteCityStops(tripId: UUID, userId: UUID)

    /** Locks the active trip row; returns (activity id, capture mode, row version) or null. */
    fun lockHistoricalTrip(tripId: UUID, userId: UUID): Triple<UUID, String, Long>?
    fun updateHistoricalActivity(activityId: UUID, userId: UUID, travelMode: TravelMode, startAtMillis: Long?, endAtMillis: Long?)
    fun updateHistoricalTrip(
        tripId: UUID, userId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode,
        startsOn: LocalDate?, endsOn: LocalDate?, startTime: LocalTime?, endTime: LocalTime?, timeZoneId: String?, notes: String?
    )

    fun hasActiveRecording(userId: UUID): Boolean
    fun insertRecordingActivity(activityId: UUID, userId: UUID, travelMode: TravelMode)
    fun insertRecordingTrip(id: UUID, userId: UUID, activityId: UUID, title: String, titleIsCustom: Boolean, travelMode: TravelMode, startedAt: Instant, notes: String?)

    /** Locks the active trip row for a track append; (status, capture mode, started at) or null. */
    fun lockTripForAppend(tripId: UUID, userId: UUID): Triple<String, String, Instant>?
    fun findLastTrackPoint(tripId: UUID): Pair<Long, Instant>?
    fun findTrackPointByClientSample(tripId: UUID, clientSampleId: UUID): StoredTrackPoint?
    fun insertTrackPoint(tripId: UUID, userId: UUID, point: TrackPointInput)
    fun touchTrip(tripId: UUID)

    fun lockActiveRecording(tripId: UUID, userId: UUID): ActiveRecording?
    fun countTrackPoints(tripId: UUID, userId: UUID): Long
    /** Returns the number of rows completed (0 when it was already stopped). */
    fun completeRecording(tripId: UUID, userId: UUID, endedAt: Instant): Int
    fun completeRecordingActivity(tripId: UUID, userId: UUID, startedAt: Instant, endedAt: Instant)

    fun listTripIds(userId: UUID): List<UUID>
    /** Includes soft-deleted trips so a replay cannot recreate one. */
    fun hasTripEntry(userId: UUID, tripId: UUID): Boolean
    fun findTrip(userId: UUID, tripId: UUID): RoadTripRow?
    fun findCityStops(userId: UUID, tripId: UUID, languageExactTag: String, languageBaseTag: String): List<RoadTripCityStop>
    /** (point count, last sequence number). */
    fun findTrackStats(userId: UUID, tripId: UUID): Pair<Long, Long?>
    fun findGpsDistanceKm(userId: UUID, tripId: UUID): Double
    fun findTrackPoints(userId: UUID, tripId: UUID): List<RoadTripTrackPoint>
    /** Great-circle km between the stop at [ordinal] and its predecessor; null when either city has no primary geometry. */
    fun findStraightLineKm(userId: UUID, tripId: UUID, ordinal: Int): Double?

    fun lockTripActivityId(tripId: UUID, userId: UUID): UUID?
    fun endActiveRecording(tripId: UUID, userId: UUID)
    fun softDeleteActivity(activityId: UUID, userId: UUID)
}

/** A persisted GPS sample as compared for idempotent retries. */
data class StoredTrackPoint(val sequenceNo: Long, val recordedAt: Instant, val latitude: Double, val longitude: Double, val accuracyMeters: Double, val discontinuityBefore: Boolean = false)

data class ActiveRecording(
    val status: String,
    val captureMode: String,
    val travelMode: TravelMode,
    val startedAt: Instant,
    val activityId: UUID
)

data class RoadTripRow(
    val id: UUID,
    val activityId: UUID,
    val title: String,
    val captureMode: String,
    val travelMode: String,
    val status: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val startTime: LocalTime?,
    val endTime: LocalTime?,
    val timeZoneId: String?,
    val startedAt: Instant?,
    val endedAt: Instant?,
    val notes: String?,
    val rowVersion: Long,
    val createdAt: Instant,
    val titleIsCustom: Boolean,
    val datePrecision: String = "EXACT_DAY",
    val dateSemantics: String = "DURATION",
    val timeMetaJson: String? = null,
    val orderMode: String = "ORDERED",
    val journeyId: UUID? = null
)
